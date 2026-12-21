package ru.itmo.plugins.quiz.persistence;

/** Immutable receipt data; replay never needs a managed entity or a dirty-check snapshot. */
public record ReceiptSnapshot(
    String kind, byte[] payloadHash, String outcomeCode, int httpStatus, String resultJson) {}
