package ru.itmo.plugins.quiz.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

@Transactional
public interface MemberRepository extends JpaRepository<MemberEntity, MemberId> {
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("update MemberEntity m set m.present=false where m.activationId=:activation")
  int absent(UUID activation);

  @Query(
      "select m from MemberEntity m where m.activationId=:activation and m.subjectId in :subjects")
  List<MemberEntity> existing(UUID activation, Collection<String> subjects);
}
