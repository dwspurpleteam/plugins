package ru.itmo.plugins.quiz.persistence;

import java.io.Serializable;
import java.util.UUID;

public record AnswerId(UUID questionId, String subjectId) implements Serializable {}
