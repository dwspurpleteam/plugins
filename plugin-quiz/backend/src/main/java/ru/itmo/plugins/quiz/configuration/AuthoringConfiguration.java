package ru.itmo.plugins.quiz.configuration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.plugins.quiz.application.AnswerService;
import ru.itmo.plugins.quiz.application.CommandReceiptStore;
import ru.itmo.plugins.quiz.application.QuizAuthoringService;
import ru.itmo.plugins.quiz.application.QuizCommandService;
import ru.itmo.plugins.quiz.application.QuizQueryService;
import ru.itmo.plugins.quiz.application.QuizTime;
import ru.itmo.plugins.quiz.application.QuizTimers;
import ru.itmo.plugins.quiz.application.TemplateService;
import ru.itmo.plugins.quiz.persistence.ActivationRepository;
import ru.itmo.plugins.quiz.persistence.AnswerRepository;
import ru.itmo.plugins.quiz.persistence.AuditRepository;
import ru.itmo.plugins.quiz.persistence.CohortRepository;
import ru.itmo.plugins.quiz.persistence.OptionRepository;
import ru.itmo.plugins.quiz.persistence.PostgresClock;
import ru.itmo.plugins.quiz.persistence.QuestionRepository;
import ru.itmo.plugins.quiz.persistence.QuizAuthoringStore;
import ru.itmo.plugins.quiz.persistence.QuizEntity;
import ru.itmo.plugins.quiz.persistence.QuizLifecycleRepository;
import ru.itmo.plugins.quiz.persistence.QuizRepository;
import ru.itmo.plugins.quiz.persistence.QuizTemplateRepository;
import ru.itmo.plugins.quiz.persistence.ReceiptRepository;
import ru.itmo.plugins.quiz.persistence.SelectionRepository;
import ru.itmo.plugins.quiz.persistence.StatisticsRepository;

@Configuration(proxyBeanMethods = false)
@org.springframework.boot.persistence.autoconfigure.EntityScan(
    basePackageClasses = QuizEntity.class)
@org.springframework.data.jpa.repository.config.EnableJpaRepositories(
    basePackageClasses = QuizRepository.class)
@org.springframework.context.annotation.Import({
  QuizAuthoringStore.class,
  QuizLifecycleRepository.class
})
public class AuthoringConfiguration {
  @Bean
  CommandReceiptStore commandReceipts(
      ActivationRepository activations,
      ReceiptRepository receipts,
      TransactionTemplate transactions,
      org.springframework.context.ApplicationEventPublisher publisher,
      io.micrometer.core.instrument.MeterRegistry metrics) {
    var store =
        new CommandReceiptStore(activations, receipts, transactions, publisher::publishEvent);
    store.metrics(metrics);
    return store;
  }

  @Bean
  QuizAuthoringService quizAuthoring(
      QuizAuthoringStore store, TransactionTemplate transactions, CommandReceiptStore receipts) {
    return new QuizAuthoringService(store, transactions, receipts);
  }

  @Bean
  TemplateService templateService(
      QuizTemplateRepository templates,
      PostgresClock clock,
      TransactionTemplate transactions,
      CommandReceiptStore receipts) {
    return new TemplateService(templates, clock, transactions, receipts);
  }

  @Bean
  QuizTime quizTime(PostgresClock clock) {
    return QuizTime.postgres(clock);
  }

  @Bean
  QuizTimers quizTimers(
      ActivationRepository activations,
      QuizRepository quizzes,
      QuestionRepository questions,
      CohortRepository cohorts,
      AuditRepository audit,
      TransactionTemplate transactions,
      QuizTime time,
      org.springframework.context.ApplicationEventPublisher publisher,
      ru.itmo.plugins.quiz.runtime.SingletonFence fence) {
    return new QuizTimers(
        activations,
        quizzes,
        questions,
        cohorts,
        audit,
        transactions,
        time,
        publisher::publishEvent,
        fence::isRunning);
  }

  @Bean
  QuizCommandService quizCommands(
      ActivationRepository activations,
      QuizRepository runs,
      QuestionRepository questions,
      CommandReceiptStore receipts,
      QuizAuthoringService quizzes,
      QuizTimers timers) {
    return new QuizCommandService(activations, runs, questions, receipts, quizzes, timers);
  }

  @Bean
  QuizQueryService quizQueries(
      ActivationRepository activations,
      QuizRepository quizzes,
      QuestionRepository questions,
      OptionRepository options,
      AnswerRepository answers,
      SelectionRepository selections,
      StatisticsRepository statistics,
      TransactionTemplate transactions,
      QuizTimers timers) {
    return new QuizQueryService(
        activations,
        quizzes,
        questions,
        options,
        answers,
        selections,
        statistics,
        transactions,
        timers);
  }

  @Bean
  AnswerService answers(
      QuestionRepository questions,
      OptionRepository options,
      AnswerRepository answers,
      SelectionRepository selections,
      CohortRepository cohorts,
      QuizRepository runs,
      CommandReceiptStore receipts,
      QuizAuthoringService quizzes,
      QuizTimers timers) {
    return new AnswerService(
        questions, options, answers, selections, cohorts, runs, receipts, quizzes, timers);
  }
}
