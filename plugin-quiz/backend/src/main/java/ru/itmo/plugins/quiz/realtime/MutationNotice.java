package ru.itmo.plugins.quiz.realtime;

import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Internal routing metadata, never serialized onto a browser stream. */
public record MutationNotice(
    UUID activationId, String subjectId, boolean moderatorOnly, boolean ended) {
  public static void afterCommit(Consumer<MutationNotice> publisher, MutationNotice notice) {
    if (!TransactionSynchronizationManager.isSynchronizationActive())
      throw new IllegalStateException("Notification requires a transaction");
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            publisher.accept(notice);
          }
        });
  }
}
