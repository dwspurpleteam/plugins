package ru.itmo.plugins.quiz.application;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.Instant;
import java.util.*;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.*;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;

class QuizAuditTest {
  @Test
  void logsOnlyFixedMetadataAfterCommitAndNeverPayloadOrUncommittedLifecycle() {
    var logger = (Logger) LoggerFactory.getLogger(QuizAudit.class);
    var captured = new ListAppender<ILoggingEvent>();
    captured.start();
    logger.addAppender(captured);
    UUID activation = UUID.randomUUID(),
        quiz = UUID.randomUUID(),
        question = UUID.randomUUID(),
        request = UUID.randomUUID();
    var jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString(), eq(quiz)))
        .thenReturn(Map.of("activation_id", activation, "call_id", "RM_audit", "quiz_id", quiz));
    try {
      TransactionSynchronizationManager.initSynchronization();
      QuizAudit.afterCommit(jdbc, quiz, question, "QUESTION_CLOSED", "DEADLINE");
      assertTrue(captured.list.isEmpty());
      var pending = TransactionSynchronizationManager.getSynchronizations();
      TransactionSynchronizationManager.clearSynchronization();
      pending.forEach(TransactionSynchronization::afterCommit);
      assertEquals(1, captured.list.size());
      assertTrue(captured.list.getFirst().getFormattedMessage().contains(question.toString()));
      TransactionSynchronizationManager.initSynchronization();
      QuizAudit.afterCommit(jdbc, quiz, question, "QUESTION_CLOSED", "DEADLINE");
      var rolledBack = TransactionSynchronizationManager.getSynchronizations();
      TransactionSynchronizationManager.clearSynchronization();
      rolledBack.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
      assertEquals(1, captured.list.size());
      var principal =
          new LaunchPrincipal(
              activation,
              "RM_audit\nforged",
              "room",
              "private-subject",
              "quiz",
              "device",
              "speaker",
              List.of("quiz:answer"),
              Instant.now().plusSeconds(60),
              true);
      QuizAudit.outcome(
          principal,
          request,
          "ANSWER:" + quiz,
          Map.of(
              "questionId",
              question.toString(),
              "optionIds",
              List.of("secret-choice"),
              "grant",
              "secret-grant"),
          "ACCEPTED");
      String message = captured.list.getLast().getFormattedMessage();
      for (String secret :
          List.of("private-subject", "secret-choice", "secret-grant", "forged", "\n"))
        assertFalse(message.contains(secret));
      assertTrue(message.contains("outcome=ACCEPTED"));
      assertTrue(message.contains("call=unavailable"));
    } finally {
      if (TransactionSynchronizationManager.isSynchronizationActive())
        TransactionSynchronizationManager.clearSynchronization();
      logger.detachAppender(captured);
      captured.stop();
    }
  }
}
