package ru.itmo.plugins.quiz.persistence;

import java.util.UUID;

public record SelectionView(UUID questionId, UUID optionId) {}
