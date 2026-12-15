package ru.itmo.plugins.quiz.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface ObservationRepository extends Repository<ActivationEntity, UUID> {
  @Query(
      value =
          """
          SELECT count(*) FILTER(WHERE status<>'STOPPED') AS active,
                             count(*) FILTER(WHERE status<>'STOPPED' AND sdk_status<>'CONNECTED') AS degraded,
                             coalesce(max(greatest(0,extract(epoch FROM clock_timestamp()-coalesce(roster_observed_at,created_at)))) FILTER(WHERE status<>'STOPPED'),0)::bigint AS roster_age,
                             coalesce(max(greatest(0,extract(epoch FROM clock_timestamp()-stopped_at))) FILTER(WHERE status='STOPPED' AND call_end_confirmed_at IS NULL),0)::bigint AS unknown_age
                         FROM activation
          """,
      nativeQuery = true)
  PlatformMetrics metrics();

  @Query(
      value =
          "select count(*) from pg_stat_activity where usename=current_user and"
              + " wait_event_type='Lock'",
      nativeQuery = true)
  long lockWaiters();
}
