package ru.itmo.plugins.quiz.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;
import static ru.itmo.plugins.quiz.application.QuizViews.*;

/** Every response is assembled inside a single read-only PostgreSQL repeatable-read snapshot. */
public final class QuizQueryService {
  private final JdbcTemplate jdbc;
  private final TransactionTemplate reads;
  private final QuizTimers timers;

  public QuizQueryService(JdbcTemplate jdbc, TransactionTemplate transactions, QuizTimers timers) {
    this.jdbc = jdbc;
    this.timers = timers;
    reads = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
    reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    reads.setReadOnly(true);
  }

  public Object state(LaunchPrincipal principal, UUID quizId) {
    CommandReceiptStore.require(principal, "quiz:read");
    timers.catchUp(principal);
    return reads.execute(
        status -> {
          var activation = activation(principal);
          var c = context(principal, quizId, false);
          boolean moderator = moderator(principal);
          var q = c == null ? null : c.quiz;
          var current = c == null ? null : c.current();
          OwnAnswer own = current == null ? null : c.answers.get((UUID) current.get("id"));
          var history =
              c == null
                  ? new HistoryPage(List.of(), new Page(false, null))
                  : history(c, moderator, null, 5);
          long control = q == null ? 0 : number(q, "control_version");
          var info =
              q == null
                  ? null
                  : new QuizInfo(
                      (String) q.get("title"),
                      (String) q.get("state"),
                      c.questions.size(),
                      Objects.toString(q.get("timer_mode"), "MANUAL"),
                      Objects.toString(q.get("reveal"), "AFTER_QUIZ"),
                      !Boolean.FALSE.equals(q.get("allow_change")));
          var safeCurrent =
              current == null
                  ? null
                  : new CurrentQuestion(
                      current.get("id").toString(),
                      ordinal(current),
                      (String) current.get("text"),
                      (String) current.get("choice_type"),
                      c.safeOptions(current),
                      (String) current.get("state"),
                      time(current.get("opened_at")),
                      time(current.get("deadline")),
                      (String) current.get("close_reason"));
          var feedback = current == null ? null : feedback(c, current, moderator);
          var personal =
              q != null && Set.of("COMPLETED", "CANCELLED").contains(q.get("state"))
                  ? personal(c, moderator)
                  : null;
          var actions = actions(principal, c, own);
          String now = timers.now().toString();
          String id = q == null ? null : q.get("id").toString();
          String deadline = q == null ? null : time(q.get("quiz_deadline"));
          String reason = q == null ? null : (String) q.get("end_reason");
          if (!moderator)
            return new ParticipantSnapshot(
                principal.activationId().toString(),
                principal.callId(),
                id,
                now,
                control,
                actions,
                info,
                safeCurrent,
                deadline,
                own,
                feedback,
                personal,
                history.items(),
                history.page(),
                reason,
                "speaker",
                new ViewVersion(control, own == null ? 0 : own.revision()));
          String observed = time(activation.get("roster_observed_at"));
          boolean stale =
              observed == null
                  || Instant.parse(observed).isBefore(Instant.parse(now).minusSeconds(10));
          return new ModeratorSnapshot(
              principal.activationId().toString(),
              principal.callId(),
              id,
              now,
              control,
              actions,
              info,
              safeCurrent,
              deadline,
              own,
              feedback,
              personal,
              history.items(),
              history.page(),
              reason,
              "moderator",
              q == null ? 0 : number(q, "state_version"),
              c == null ? null : stats(c, current, true),
              new Roster(observed, stale),
              new PlatformStatus(
                  (String) activation.get("sdk_status"),
                  stale,
                  (String) activation.get("recovery_diagnostic")));
        });
  }

  public HistoryPage history(LaunchPrincipal principal, UUID quiz, Integer before, int limit) {
    CommandReceiptStore.require(principal, "quiz:read");
    timers.catchUp(principal);
    if (limit < 1 || limit > 20 || (before != null && before < 1))
      throw new QuizFailure(422, "INVALID_PAGE");
    return reads.execute(
        status -> {
          activation(principal);
          return history(context(principal, quiz, true), moderator(principal), before, limit);
        });
  }

  public Object results(LaunchPrincipal principal, UUID quiz, UUID question) {
    CommandReceiptStore.require(principal, "quiz:read");
    timers.catchUp(principal);
    return reads.execute(
        status -> {
          activation(principal);
          var c = context(principal, quiz, true);
          if (!Set.of("COMPLETED", "CANCELLED").contains(c.quiz.get("state")))
            throw new QuizFailure(409, "RESULTS_NOT_AVAILABLE");
          Map<String, Object> detail = null;
          if (question != null)
            detail =
                c.questions.stream()
                    .filter(q -> question.equals(q.get("id")))
                    .findFirst()
                    .orElseThrow(() -> new QuizFailure(404, "QUESTION_NOT_FOUND"));
          if (!moderator(principal)) return personal(c, false);
          var data = new HashMap<String, Object>();
          data.put("quizId", quiz.toString());
          data.put(
              "questions",
              c.questions.stream()
                  .map(
                      q ->
                          Map.of(
                              "questionId",
                              q.get("id").toString(),
                              "ordinal",
                              ordinal(q),
                              "state",
                              q.get("state"),
                              "stats",
                              stats(c, q, false)))
                  .toList());
          data.put("stats", stats(c, null, true));
          long opportunities =
              c.counts.values().stream()
                  .mapToLong(r -> ((Number) r.get("graded_count")).longValue())
                  .sum();
          long correct =
              c.counts.values().stream().mapToLong(r -> number(r, "correct_count")).sum();
          data.put("gradedOpportunityCount", opportunities);
          data.put("exactCorrectOpportunityCount", correct);
          data.put("percentage", Grading.percentage(correct, opportunities));
          if (detail != null)
            data.put(
                "questionDetail",
                Map.of("questionId", question.toString(), "stats", stats(c, detail, true)));
          return data;
        });
  }

  private Map<String, Object> activation(LaunchPrincipal principal) {
    if (!principal.expiresAt().isAfter(Instant.now())) throw new QuizFailure(401, "GRANT_EXPIRED");
    var rows =
        jdbc.queryForList(
            "SELECT * FROM activation WHERE id=? AND call_id=? AND room_id=? AND status='ACTIVE'",
            principal.activationId(),
            principal.callId(),
            principal.roomId());
    if (rows.size() != 1) throw new QuizFailure(404, "ACTIVATION_BINDING_MISMATCH");
    return rows.getFirst();
  }

  private Context context(LaunchPrincipal principal, UUID id, boolean required) {
    var rows =
        id == null
            ? jdbc.queryForList(
                "SELECT * FROM quiz WHERE activation_id=? ORDER BY created_at DESC,id DESC LIMIT 1",
                principal.activationId())
            : jdbc.queryForList(
                "SELECT * FROM quiz WHERE id=? AND activation_id=?", id, principal.activationId());
    if (rows.isEmpty()) {
      if (required || id != null) throw new QuizFailure(404, "QUIZ_NOT_FOUND");
      return null;
    }
    var c = new Context(rows.getFirst());
    c.questions =
        jdbc.queryForList(
            "SELECT * FROM question WHERE quiz_id=? ORDER BY ordinal", c.quiz.get("id"));
    for (var option :
        jdbc.queryForList(
            "SELECT o.* FROM question_option o JOIN question q ON q.id=o.question_id WHERE q.quiz_id=? ORDER BY o.ordinal",
            c.quiz.get("id")))
      c.options
          .computeIfAbsent((UUID) option.get("question_id"), ignored -> new ArrayList<>())
          .add(option);
    var selections = new HashMap<UUID, List<String>>();
    for (var selection :
        jdbc.queryForList(
            "SELECT s.question_id,s.option_id FROM answer_selection s JOIN question q ON q.id=s.question_id WHERE q.quiz_id=? AND s.subject_id=? ORDER BY s.option_id",
            c.quiz.get("id"),
            principal.subjectId()))
      selections
          .computeIfAbsent((UUID) selection.get("question_id"), ignored -> new ArrayList<>())
          .add(selection.get("option_id").toString());
    for (var answer :
        jdbc.queryForList(
            "SELECT a.* FROM answer a JOIN question q ON q.id=a.question_id WHERE q.quiz_id=? AND a.subject_id=?",
            c.quiz.get("id"),
            principal.subjectId())) {
      UUID question = (UUID) answer.get("question_id");
      c.answers.put(
          question,
          new OwnAnswer(
              question.toString(),
              selections.getOrDefault(question, List.of()),
              number(answer, "revision"),
              time(answer.get("accepted_at"))));
    }
    if (moderator(principal)) {
      for (var count :
          jdbc.queryForList(
              """
                WITH keys AS (SELECT q.id,coalesce(array_agg(o.id ORDER BY o.id) FILTER(WHERE o.is_correct),ARRAY[]::uuid[]) AS key
                    FROM question q LEFT JOIN question_option o ON o.question_id=q.id WHERE q.quiz_id=? GROUP BY q.id),
                selections AS (SELECT s.question_id,s.subject_id,array_agg(s.option_id ORDER BY s.option_id) AS selected
                    FROM answer_selection s JOIN question q ON q.id=s.question_id WHERE q.quiz_id=? GROUP BY s.question_id,s.subject_id)
                SELECT k.id,count(p.subject_id) AS expected_count,count(s.subject_id) AS answered_count,
                    count(p.subject_id) FILTER(WHERE cardinality(k.key)>0) AS graded_count,
                    count(s.subject_id) FILTER(WHERE cardinality(k.key)>0 AND s.selected=k.key) AS correct_count,
                    count(s.subject_id) FILTER(WHERE cardinality(k.key)>0 AND s.selected<>k.key AND s.selected && k.key) AS partial_count,
                    count(s.subject_id) FILTER(WHERE cardinality(k.key)>0 AND NOT(s.selected && k.key)) AS incorrect_count,
                    count(s.subject_id) FILTER(WHERE cardinality(k.key)=0) AS ungraded_count
                FROM keys k LEFT JOIN question_participant p ON p.question_id=k.id
                    LEFT JOIN selections s ON s.question_id=p.question_id AND s.subject_id=p.subject_id GROUP BY k.id
                """,
              c.quiz.get("id"),
              c.quiz.get("id"))) c.counts.put((UUID) count.get("id"), count);
      for (var count :
          jdbc.queryForList(
              "SELECT s.question_id,s.option_id,count(*) AS votes FROM answer_selection s JOIN question q ON q.id=s.question_id WHERE q.quiz_id=? GROUP BY s.question_id,s.option_id",
              c.quiz.get("id")))
        c.votes.put(count.get("option_id").toString(), number(count, "votes"));
    }
    return c;
  }

  private static HistoryPage history(Context c, boolean moderator, Integer before, int limit) {
    var eligible =
        c.questions.stream()
            .filter(q -> "CLOSED".equals(q.get("state")) && (before == null || ordinal(q) < before))
            .sorted(Comparator.comparingInt(QuizQueryService::ordinal).reversed())
            .toList();
    var page =
        eligible.stream()
            .limit(limit)
            .map(
                q ->
                    new HistoryItem(
                        q.get("id").toString(),
                        ordinal(q),
                        (String) q.get("text"),
                        (String) q.get("choice_type"),
                        c.safeOptions(q),
                        (String) q.get("close_reason"),
                        c.answers.get((UUID) q.get("id")),
                        feedback(c, q, moderator)))
            .toList();
    boolean more = eligible.size() > limit;
    return new HistoryPage(page, new Page(more, more ? page.getLast().ordinal() : null));
  }

  private static Feedback feedback(Context c, Map<String, Object> question, boolean moderator) {
    boolean cancelledClose =
        Set.of("CALL_ENDED", "ACTIVATION_STOPPED")
            .contains(Objects.toString(question.get("close_reason"), ""));
    boolean reveal =
        moderator
            || (!cancelledClose
                && ("AFTER_QUESTION".equals(c.quiz.get("reveal"))
                        && "CLOSED".equals(question.get("state"))
                    || "AFTER_QUIZ".equals(c.quiz.get("reveal"))
                        && "COMPLETED".equals(c.quiz.get("state"))));
    if (!reveal) return null;
    var key = c.key(question);
    var own = c.answers.get((UUID) question.get("id"));
    return new Feedback(
        Grading.grade(key, own == null ? Set.of() : Set.copyOf(own.optionIds())),
        key.stream().sorted().toList());
  }

  private static Map<String, Object> personal(Context c, boolean moderator) {
    if (!moderator
        && (!"COMPLETED".equals(c.quiz.get("state")) || "NEVER".equals(c.quiz.get("reveal"))))
      return Map.of("hidden", true);
    var grades = new HashMap<String, Long>();
    for (var q : c.questions)
      if (!"NOT_OPENED".equals(q.get("state"))) {
        var own = c.answers.get((UUID) q.get("id"));
        String grade =
            Grading.grade(c.key(q), own == null ? Set.of() : Set.copyOf(own.optionIds()));
        grades.merge(grade, 1L, Long::sum);
      }
    long correct = grades.getOrDefault("CORRECT", 0L),
        denominator =
            grades.entrySet().stream()
                .filter(e -> !"UNGRADED".equals(e.getKey()))
                .mapToLong(Map.Entry::getValue)
                .sum();
    var result = new HashMap<String, Object>();
    result.put("hidden", false);
    result.put("correctCount", correct);
    result.put("partialCount", grades.getOrDefault("PARTIAL", 0L));
    result.put("incorrectCount", grades.getOrDefault("INCORRECT", 0L));
    result.put("unansweredCount", grades.getOrDefault("UNANSWERED", 0L));
    result.put("ungradedCount", grades.getOrDefault("UNGRADED", 0L));
    result.put("denominator", denominator);
    result.put("percentage", Grading.percentage(correct, denominator));
    return result;
  }

  private static Map<String, Object> stats(
      Context c, Map<String, Object> question, boolean detail) {
    var result = new HashMap<String, Object>();
    var rows =
        question == null ? c.counts.values() : List.of(c.counts.get((UUID) question.get("id")));
    for (String column :
        List.of(
            "expected_count",
            "answered_count",
            "correct_count",
            "partial_count",
            "incorrect_count",
            "ungraded_count")) {
      String[] words = column.split("_");
      String name = words[0] + Character.toUpperCase(words[1].charAt(0)) + words[1].substring(1);
      long value = rows.stream().mapToLong(r -> number(r, column)).sum();
      result.put(
          name,
          (question != null
                      ? c.key(question).isEmpty()
                      : c.questions.stream().allMatch(q -> c.key(q).isEmpty()))
                  && Set.of("correct_count", "partial_count", "incorrect_count").contains(column)
              ? null
              : value);
    }
    result.put(
        "pendingCount",
        ((Number) result.get("expectedCount")).longValue()
            - ((Number) result.get("answeredCount")).longValue());
    if (detail) {
      result.put(
          "optionCounts",
          question == null
              ? List.of()
              : c.safeOptions(question).stream()
                  .map(o -> Map.of("optionId", o.id(), "count", c.votes.getOrDefault(o.id(), 0L)))
                  .toList());
      result.put(
          "openedQuestionCount",
          c.questions.stream().filter(q -> !"NOT_OPENED".equals(q.get("state"))).count());
      result.put(
          "closedQuestionCount",
          c.questions.stream().filter(q -> "CLOSED".equals(q.get("state"))).count());
    }
    if (question != null) {
      result.put("cohortBasis", question.get("cohort_basis"));
      result.put("cohortObservedAt", time(question.get("cohort_observed_at")));
    }
    return result;
  }

  private static List<String> actions(LaunchPrincipal p, Context c, OwnAnswer own) {
    var result = new ArrayList<String>();
    boolean manage = moderator(p);
    if (manage) result.add("LIBRARY");
    if (c == null || Set.of("COMPLETED", "CANCELLED").contains(c.quiz.get("state"))) {
      if (manage) result.add("CREATE");
      return result;
    }
    if (manage && Set.of("DRAFT", "READY").contains(c.quiz.get("state"))) {
      result.add("EDIT");
      result.add("READY");
      if ("READY".equals(c.quiz.get("state"))) result.add("START");
    }
    var current = c.current();
    if ("RUNNING".equals(c.quiz.get("state")) && current != null) {
      boolean open = "OPEN".equals(current.get("state"));
      if (manage) {
        result.add(open ? "CLOSE_QUESTION" : "NEXT_QUESTION");
        result.add("FINISH");
      }
      if (open
          && p.permissions().contains("quiz:answer")
          && (own == null || Boolean.TRUE.equals(c.quiz.get("allow_change")))) result.add("ANSWER");
    }
    return result;
  }

  private static boolean moderator(LaunchPrincipal p) {
    return "moderator".equals(p.role()) && p.permissions().contains("quiz:manage");
  }

  private static int ordinal(Map<String, Object> q) {
    return ((Number) q.get("ordinal")).intValue() + 1;
  }

  private static long number(Map<String, Object> row, String name) {
    return ((Number) row.get(name)).longValue();
  }

  private static String time(Object value) {
    return value == null ? null : ((Timestamp) value).toInstant().toString();
  }

  private static final class Context {
    final Map<String, Object> quiz;
    List<Map<String, Object>> questions;
    final Map<UUID, List<Map<String, Object>>> options = new HashMap<>();
    final Map<UUID, OwnAnswer> answers = new HashMap<>();
    final Map<UUID, Map<String, Object>> counts = new HashMap<>();
    final Map<String, Long> votes = new HashMap<>();

    Context(Map<String, Object> quiz) {
      this.quiz = quiz;
    }

    Map<String, Object> current() {
      return questions.stream()
          .filter(
              q ->
                  q.get("id").equals(quiz.get("current_question_id"))
                      && !"NOT_OPENED".equals(q.get("state")))
          .findFirst()
          .orElse(null);
    }

    List<SafeOption> safeOptions(Map<String, Object> q) {
      return options.getOrDefault((UUID) q.get("id"), List.of()).stream()
          .map(o -> new SafeOption(o.get("id").toString(), (String) o.get("text")))
          .toList();
    }

    Set<String> key(Map<String, Object> q) {
      var key = new HashSet<String>();
      for (var o : options.getOrDefault((UUID) q.get("id"), List.of()))
        if (Boolean.TRUE.equals(o.get("is_correct"))) key.add(o.get("id").toString());
      return key;
    }
  }
}
