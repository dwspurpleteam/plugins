package ru.itmo.plugins.quiz.persistence;

import java.util.UUID;

public record OptionVotes(UUID optionId, long votes) {}
