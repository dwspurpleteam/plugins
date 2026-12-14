package ru.itmo.plugins.quiz.realtime;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import ru.itmo.plugins.quiz.application.QuizFailure;
import ru.itmo.plugins.quiz.platform.*;
import ru.itmo.plugins.quiz.runtime.SingletonFence;

/** Ephemeral bounded invalidations. No answer selections, keys or shared participant sequence. */
@Component
public final class NotificationHub implements SmartLifecycle {
  private final MeetContextClient meet;
  private final JdbcTemplate jdbc;
  private final SingletonFence fence;
  private final io.micrometer.core.instrument.MeterRegistry metrics;
  private final ConcurrentMap<UUID, Session> sessions = new ConcurrentHashMap<>();
  private ScheduledExecutorService clock;
  private ThreadPoolExecutor sends, checks;
  private volatile boolean running;

  public NotificationHub(
      MeetContextClient meet,
      JdbcTemplate jdbc,
      SingletonFence fence,
      io.micrometer.core.instrument.MeterRegistry metrics) {
    this.meet = meet;
    this.jdbc = jdbc;
    this.fence = fence;
    this.metrics = metrics;
    metrics.gauge("quiz.streams.active", sessions, Map::size);
  }

  @Override
  public synchronized void start() {
    if (running) return;
    sends = pool("quiz-sse-send", 8, 128);
    checks = pool("quiz-sse-auth", 16, 512);
    clock =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("quiz-sse-clock").factory());
    running = true;
    clock.scheduleWithFixedDelay(this::tick, 100, 100, TimeUnit.MILLISECONDS);
  }

  private static ThreadPoolExecutor pool(String name, int size, int capacity) {
    return new ThreadPoolExecutor(
        size,
        size,
        0,
        TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(capacity),
        Thread.ofPlatform().daemon().name(name, 0).factory(),
        new ThreadPoolExecutor.AbortPolicy());
  }

  public synchronized SseEmitter open(LaunchPrincipal principal, String grant) {
    if (!running || !fence.isRunning()) throw new QuizFailure(503, "RUNTIME_UNAVAILABLE");
    if (sessions.size() >= 512
        || sessions.values().stream()
                .filter(
                    s ->
                        s.principal.activationId().equals(principal.activationId())
                            && s.principal.subjectId().equals(principal.subjectId()))
                .count()
            >= 4) {
      metrics.counter("quiz.streams.rejected", "reason", "limit").increment();
      throw new QuizFailure(429, "STREAM_LIMIT");
    }
    long remaining = Duration.between(Instant.now(), principal.expiresAt()).toMillis();
    if (remaining <= 0) throw new QuizFailure(401, "GRANT_EXPIRED");
    var session = new Session(principal, grant, new SseEmitter(remaining));
    session.emitter.onCompletion(session::close);
    session.emitter.onTimeout(session::close);
    session.emitter.onError(ignored -> session.close());
    sessions.put(
        session.id,
        session); // Subscribe before sync: subsequent mutations only coalesce, never erase sync.
        return session.emitter;
  }

  @EventListener
  public void changed(MutationNotice notice) {
    for (var s : sessions.values())
      if (s.principal.activationId().equals(notice.activationId())) {
        boolean moderator = s.principal.permissions().contains("quiz:manage");
        if (notice.moderatorOnly() && !moderator) continue;
        if (notice.subjectId() != null
            && !moderator
            && !notice.subjectId().equals(s.principal.subjectId())) continue;
        if (notice.ended()) s.ended.set(true);
        s.dirty.set(true);
      }
  }

  private void tick() {
    if (!running) return;
    if (!fence.isRunning()) {
      stop();
      return;
    }
    Instant now = Instant.now();
    for (var s : sessions.values()) {
      if (!fence.isRunning()
          || !now.isBefore(s.principal.expiresAt())
          || !now.isBefore(s.verified.plusSeconds(15))) {
        s.close();
        continue;
      }
      if (!now.isBefore(s.verified.plusSeconds(8)) && s.checking.compareAndSet(false, true)) {
        try {
          checks.execute(() -> verify(s));
        } catch (RejectedExecutionException full) {
          s.close();
        }
      }
      if (Duration.between(s.lastSend, now).toSeconds() >= 15) s.heartbeat.set(true);
      if ((s.sync.get() || s.dirty.get() || s.heartbeat.get() || s.ended.get())
          && s.sending.compareAndSet(false, true)) {
        try {
          sends.execute(() -> flush(s));
        } catch (RejectedExecutionException full) {
                    // Each stream already holds only bounded dirty flags. Retry next tick without growing the queue.
                    s.sending.set(false);
          metrics.counter("quiz.streams.deferred").increment();
        }
      }
    }
  }

  private void verify(Session s) {
    try {
      var fresh = meet.verify(s.grant, s.principal.activationId());
      var p = s.principal;
      if (!fresh.callId().equals(p.callId())
          || !fresh.roomId().equals(p.roomId())
          || !fresh.subjectId().equals(p.subjectId())
          || !fresh.participantIdentity().equals(p.participantIdentity())
          || !fresh.role().equals(p.role())
          || !Set.copyOf(fresh.permissions()).equals(Set.copyOf(p.permissions()))) {
        s.close();
        return;
      }
      if (!s.closed.get()) s.verified = Instant.now();
    } catch (RuntimeException unavailableOrRevoked) {
      metrics.counter("quiz.streams.verification", "outcome", "failed").increment();
      s.close();
    } finally {
      s.checking.set(false);
    }
  }

  private void flush(Session s) {
    try {
      if (s.closed.get()
          || !fence.isRunning()
          || !Instant.now().isBefore(s.principal.expiresAt())
          || !Instant.now().isBefore(s.verified.plusSeconds(15))) {
        s.close();
        return;
      }
      boolean initial = s.sync.getAndSet(false),
          changed = s.dirty.getAndSet(false),
          ending = s.ended.getAndSet(false);
      s.heartbeat.set(false);
      var rows =
          jdbc.queryForList(
              """
                SELECT a.status,q.id,q.control_version,q.state_version,coalesce(ans.revision,0) AS revision
                FROM activation a LEFT JOIN LATERAL (SELECT id,current_question_id,control_version,state_version FROM quiz
                    WHERE activation_id=a.id ORDER BY created_at DESC,id DESC LIMIT 1) q ON true
                LEFT JOIN answer ans ON ans.question_id=q.current_question_id AND ans.subject_id=?
                WHERE a.id=? AND a.call_id=? AND a.room_id=?
                """,
              s.principal.subjectId(),
              s.principal.activationId(),
              s.principal.callId(),
              s.principal.roomId());
      if (rows.size() != 1) {
        s.close();
        return;
      }
      var row = rows.getFirst();
      ending |= "STOPPED".equals(row.get("status"));
      String type =
          ending
              ? "activation.ended"
              : initial ? "sync.required" : changed ? "state.changed" : "heartbeat";
      var data = new HashMap<String, Object>();
      long control =
          row.get("control_version") == null
              ? 0
              : ((Number) row.get("control_version")).longValue();
      String eventId = s.id + ":" + s.sequence.incrementAndGet();
      data.put("schemaVersion", 1);
      data.put("eventId", eventId);
      data.put("type", type);
      data.put("activationId", s.principal.activationId().toString());
      data.put("quizId", row.get("id") == null ? null : row.get("id").toString());
      data.put("serverTime", Instant.now().toString());
      if (s.principal.permissions().contains("quiz:manage")) {
        data.put("stateVersion", row.get("state_version") == null ? 0 : row.get("state_version"));
        data.put("controlVersion", control);
      } else
        data.put(
            "viewVersion",
            Map.of("controlVersion", control, "answerRevision", row.get("revision")));
      data.put(
          "reason",
          ending
              ? "ACTIVATION_STOPPED"
              : initial ? "SYNC" : changed ? "CONTROL_CHANGED" : "HEARTBEAT");
      if (s.closed.get()) return;
      s.emitter.send(SseEmitter.event().name(type).id(eventId).data(data));
      s.lastSend = Instant.now();
      metrics.counter("quiz.streams.events", "type", type).increment();
      if (ending) s.close();
    } catch (Exception failure) {
      s.close();
    } finally {
      s.sending.set(false);
    }
  }

  public int activeStreams() {
    return sessions.size();
  }

  @Override
  public synchronized void stop() {
    running = false;
    if (clock != null) clock.shutdownNow();
    sessions.values().forEach(Session::close);
    if (sends != null) sends.shutdownNow();
    if (checks != null) checks.shutdownNow();
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  @Override
  public int getPhase() {
    return 50;
  }

  private final class Session {
    final UUID id = UUID.randomUUID();
    final LaunchPrincipal principal;
    final String grant;
    final SseEmitter emitter;
    final AtomicBoolean sync = new AtomicBoolean(true),
        dirty = new AtomicBoolean(),
        heartbeat = new AtomicBoolean(),
        ended = new AtomicBoolean();
    final AtomicBoolean closed = new AtomicBoolean(),
        sending = new AtomicBoolean(),
        checking = new AtomicBoolean();
    final AtomicLong sequence = new AtomicLong();
    volatile Instant verified = Instant.now(), lastSend = Instant.now();

    Session(LaunchPrincipal principal, String grant, SseEmitter emitter) {
      this.principal = principal;
      this.grant = grant;
      this.emitter = emitter;
    }

    void close() {
      if (closed.compareAndSet(false, true)) {
        sessions.remove(id);
        try {
          emitter.complete();
        } catch (IllegalStateException alreadyCompleted) { /* Concurrent servlet completion already recycled the response. */ }
      }
    }
  }
}
