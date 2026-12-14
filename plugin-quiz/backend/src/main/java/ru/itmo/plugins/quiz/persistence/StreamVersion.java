package ru.itmo.plugins.quiz.persistence;

import java.util.UUID;

public interface StreamVersion {
  String getStatus();

  UUID getId();

  Long getControlVersion();

  Long getStateVersion();

  long getRevision();
}
