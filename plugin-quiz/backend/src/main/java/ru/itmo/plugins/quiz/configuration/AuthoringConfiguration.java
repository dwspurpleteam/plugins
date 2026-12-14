package ru.itmo.plugins.quiz.configuration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.plugins.quiz.application.*;

@Configuration(proxyBeanMethods = false)
public class AuthoringConfiguration {
  @Bean
  CommandReceiptStore commandReceipts(
      JdbcTemplate jdbc,
      TransactionTemplate transactions,
      org.springframework.context.ApplicationEventPublisher publisher,
      io.micrometer.core.instrument.MeterRegistry metrics) {
    var store = new CommandReceiptStore(jdbc, transactions, publisher::publishEvent);
    store.metrics(metrics);
    return store;
  }

  @Bean
  QuizAuthoringService quizAuthoring(
      JdbcTemplate jdbc, TransactionTemplate transactions, CommandReceiptStore receipts) {
    return new QuizAuthoringService(jdbc, transactions, receipts);
  }

  @Bean
  TemplateService templateService(
      JdbcTemplate jdbc, TransactionTemplate transactions, CommandReceiptStore receipts) {
    return new TemplateService(jdbc, transactions, receipts);
  }

  @Bean
  QuizTime quizTime(JdbcTemplate jdbc) {
    return QuizTime.postgres(jdbc);
  }

  @Bean
  QuizTimers quizTimers(
      JdbcTemplate jdbc,
      TransactionTemplate transactions,
      QuizTime time,
      org.springframework.context.ApplicationEventPublisher publisher,
      ru.itmo.plugins.quiz.runtime.SingletonFence fence) {
    return new QuizTimers(jdbc, transactions, time, publisher::publishEvent, fence::isRunning);
  }

  @Bean
  QuizCommandService quizCommands(
      JdbcTemplate jdbc,
      CommandReceiptStore receipts,
      QuizAuthoringService quizzes,
      QuizTimers timers) {
    return new QuizCommandService(jdbc, receipts, quizzes, timers);
  }

  @Bean
  QuizQueryService quizQueries(
      JdbcTemplate jdbc, TransactionTemplate transactions, QuizTimers timers) {
    return new QuizQueryService(jdbc, transactions, timers);
  }

  @Bean
  AnswerService answers(
      JdbcTemplate jdbc,
      CommandReceiptStore receipts,
      QuizAuthoringService quizzes,
      QuizTimers timers) {
    return new AnswerService(jdbc, receipts, quizzes, timers);
  }
}
