package ru.itmo.plugins.quiz.persistence;

import java.io.Serializable;
import java.util.UUID;

public record MemberId(UUID activationId, String subjectId) implements Serializable {}
