package ru.itmo.plugins.quiz.persistence;

public record OptionDefinitionRow(
    java.util.UUID id, java.util.UUID questionId, String text, boolean correct) {}
