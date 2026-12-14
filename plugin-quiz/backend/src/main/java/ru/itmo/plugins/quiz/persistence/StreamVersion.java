package ru.itmo.plugins.quiz.persistence;

import java.util.UUID;

public record StreamVersion(
    String status, UUID id, Long controlVersion, Long stateVersion, long revision) {}
