package ru.itmo.plugins.quiz.persistence;

import java.time.Instant;
import java.util.UUID;

public record AnswerView(UUID questionId, long revision, Instant acceptedAt) {}
