package ru.itmo.plugins.quiz.persistence;

public interface PlatformMetrics {
  long getActive();

  long getDegraded();

  long getRosterAge();

  long getUnknownAge();
}
