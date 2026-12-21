package ru.itmo.plugins.quiz.persistence;

import java.time.Instant;
import java.util.UUID;

/** One row per selected option, including an answer with no selections via the left join. */
public record OwnAnswerSelection(
    UUID questionId, long revision, Instant acceptedAt, UUID optionId) {}
