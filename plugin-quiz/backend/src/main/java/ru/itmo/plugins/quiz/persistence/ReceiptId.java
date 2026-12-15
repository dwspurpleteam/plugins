package ru.itmo.plugins.quiz.persistence;

import java.io.Serializable;
import java.util.UUID;

public record ReceiptId(UUID activationId, String subjectId, UUID requestId)
    implements Serializable {}
