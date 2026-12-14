package ru.itmo.plugins.quiz.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

@Transactional
public interface ReceiptRepository extends JpaRepository<ReceiptEntity, ReceiptId> {
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("delete from ReceiptEntity r where r.activationId=:activation")
  int purge(UUID activation);
}
