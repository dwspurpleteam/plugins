package ru.itmo.plugins.quiz.application;

import java.util.List;
import java.util.Map;

/** Deliberately separate public DTOs: participant serialization cannot contain moderator fields. */
public final class QuizViews {
  private QuizViews() {}

  public record ParticipantSnapshot(
      String activationId,
      String callId,
      String quizId,
      String serverTime,
      long controlVersion,
      List<String> allowedActions,
      QuizInfo quiz,
      CurrentQuestion currentQuestion,
      String quizDeadline,
      OwnAnswer ownAnswer,
      Feedback feedback,
      Map<String, Object> personalResult,
      List<HistoryItem> feedbackHistory,
      Page historyPage,
      String terminalReason,
      String role,
      ViewVersion viewVersion) {}

  public record ModeratorSnapshot(
      String activationId,
      String callId,
      String quizId,
      String serverTime,
      long controlVersion,
      List<String> allowedActions,
      QuizInfo quiz,
      CurrentQuestion currentQuestion,
      String quizDeadline,
      OwnAnswer ownAnswer,
      Feedback feedback,
      Map<String, Object> personalResult,
      List<HistoryItem> feedbackHistory,
      Page historyPage,
      String terminalReason,
      String role,
      long stateVersion,
      Map<String, Object> moderatorStats,
      Roster roster,
      PlatformStatus platformStatus) {}

  public record ViewVersion(long controlVersion, long answerRevision) {}

  public record QuizInfo(
      String title,
      String state,
      int totalQuestions,
      String timerMode,
      String revealPolicy,
      boolean allowChange) {}

  public record SafeOption(String id, String text) {}

  public record CurrentQuestion(
      String id,
      int ordinal,
      String text,
      String choiceType,
      List<SafeOption> options,
      String state,
      String openedAt,
      String deadline,
      String closeReason) {}

  public record OwnAnswer(
      String questionId, List<String> optionIds, long revision, String acceptedAt) {}

  public record Feedback(String status, List<String> correctOptionIds) {}

  public record HistoryItem(
      String questionId,
      int ordinal,
      String text,
      String choiceType,
      List<SafeOption> options,
      String closeReason,
      OwnAnswer ownAnswer,
      Feedback feedback) {}

  public record Page(boolean hasMore, Integer nextBeforeOrdinal) {}

  public record HistoryPage(List<HistoryItem> items, Page page) {}

  public record Roster(String observedAt, boolean stale) {}

  public record PlatformStatus(
      String sdkStatus,
      boolean reconcilePending,
      @com.fasterxml.jackson.annotation.JsonInclude(
              com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
          String diagnosticCode) {}
}
