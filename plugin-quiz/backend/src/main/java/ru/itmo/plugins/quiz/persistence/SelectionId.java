package ru.itmo.plugins.quiz.persistence;

import java.io.Serializable;
import java.util.UUID;

public record SelectionId(UUID questionId, String subjectId, UUID optionId)
    implements Serializable {}
