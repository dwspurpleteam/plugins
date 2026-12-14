package ru.itmo.plugins.quiz.persistence;

import java.util.UUID;

public record AuditBinding(UUID activationId, String callId, UUID quizId) {}
