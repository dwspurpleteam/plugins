package ru.itmo.plugins.quiz.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

@Transactional
public interface ReceiptRepository extends JpaRepository<ReceiptEntity, ReceiptId> {
  @Query(
      "select new ru.itmo.plugins.quiz.persistence.ReceiptSnapshot(r.kind,r.payloadHash,"
          + "r.outcomeCode,r.httpStatus,r.resultJson) from ReceiptEntity r where"
          + " r.activationId=:activation and r.subjectId=:subject and r.requestId=:request")
  Optional<ReceiptSnapshot> snapshot(UUID activation, String subject, UUID request);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("delete from ReceiptEntity r where r.activationId=:activation")
  int purge(UUID activation);
}
