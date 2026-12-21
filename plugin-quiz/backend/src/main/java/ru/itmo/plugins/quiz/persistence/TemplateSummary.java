package ru.itmo.plugins.quiz.persistence;

import java.time.Instant;
import java.util.UUID;

public record TemplateSummary(
    UUID id, String title, String state, long version, Instant updatedAt) {}
