package ru.itmo.plugins.quiz.configuration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.plugins.quiz.application.*;

@Configuration(proxyBeanMethods = false)
@org.springframework.boot.persistence.autoconfigure.EntityScan(
    basePackageClasses = ru.itmo.plugins.quiz.persistence.QuizEntity.class)
@org.springframework.data.jpa.repository.config.EnableJpaRepositories(
    basePackageClasses = ru.itmo.plugins.quiz.persistence.QuizRepository.class)
@org.springframework.context.annotation.Import(
    ru.itmo.plugins.quiz.persistence.QuizAuthoringStore.class)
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
      ru.itmo.plugins.quiz.persistence.QuizAuthoringStore store,
      TransactionTemplate transactions,
      CommandReceiptStore receipts) {
    return new QuizAuthoringService(store, transactions, receipts);
  }

  @Bean
  TemplateService templateService(
      ru.itmo.plugins.quiz.persistence.QuizTemplateRepository templates,
      ru.itmo.plugins.quiz.persistence.PostgresClock clock,
      TransactionTemplate transactions,
      CommandReceiptStore receipts) {
    return new TemplateService(templates, clock, transactions, receipts);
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
