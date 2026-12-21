package ru.itmo.plugins.quiz.persistence;

import java.time.Instant;
import java.util.UUID;

public interface DeadlineCandidate {
  UUID getActivationId();

  Instant getDue();
}
