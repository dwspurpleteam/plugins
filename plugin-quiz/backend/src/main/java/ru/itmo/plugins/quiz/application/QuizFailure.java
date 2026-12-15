package ru.itmo.plugins.quiz.application;

public final class QuizFailure extends RuntimeException {
  private final int status;

  public QuizFailure(int status, String code) {
    super(code);
    this.status = status;
  }

  public int status() {
    return status;
  }
}
