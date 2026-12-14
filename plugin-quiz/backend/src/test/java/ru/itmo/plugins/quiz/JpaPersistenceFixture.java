package ru.itmo.plugins.quiz;

import jakarta.persistence.EntityManager;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.plugins.quiz.persistence.ActivationRepository;
import ru.itmo.plugins.quiz.persistence.AnswerRepository;
import ru.itmo.plugins.quiz.persistence.AuditRepository;
import ru.itmo.plugins.quiz.persistence.CohortRepository;
import ru.itmo.plugins.quiz.persistence.DeadlineRepository;
import ru.itmo.plugins.quiz.persistence.MemberRepository;
import ru.itmo.plugins.quiz.persistence.OptionRepository;
import ru.itmo.plugins.quiz.persistence.PostgresClock;
import ru.itmo.plugins.quiz.persistence.QuestionRepository;
import ru.itmo.plugins.quiz.persistence.QuizAuthoringStore;
import ru.itmo.plugins.quiz.persistence.QuizLifecycleRepository;
import ru.itmo.plugins.quiz.persistence.QuizRepository;
import ru.itmo.plugins.quiz.persistence.QuizTemplateRepository;
import ru.itmo.plugins.quiz.persistence.ReceiptRepository;
import ru.itmo.plugins.quiz.persistence.SelectionRepository;
import ru.itmo.plugins.quiz.persistence.StatisticsRepository;
import ru.itmo.plugins.quiz.persistence.StreamRepository;

/**
 * Production repository proxies and transaction manager, with JDBC retained only for assertions.
 */
public final class JpaPersistenceFixture implements AutoCloseable {
  private final AnnotationConfigApplicationContext context;
  public final EntityManager entities;
  public final TransactionTemplate transactions;
  public final QuizTemplateRepository templates;
  public final PostgresClock clock;
  public final ActivationRepository activations;
  public final QuizRepository quizzes;
  public final QuestionRepository questions;
  public final OptionRepository options;
  public final AnswerRepository answers;
  public final SelectionRepository selections;
  public final ReceiptRepository receipts;
  public final CohortRepository cohorts;
  public final MemberRepository members;
  public final AuditRepository audit;
  public final StatisticsRepository statistics;
  public final StreamRepository streams;
  public final DeadlineRepository deadlines;
  public final ru.itmo.plugins.quiz.persistence.ObservationRepository observation;
  public final QuizAuthoringStore authoring;
  public final QuizLifecycleRepository lifecycle;

  @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
  @org.springframework.data.jpa.repository.config.EnableJpaRepositories(
      basePackageClasses = QuizRepository.class)
  static class Repositories {}

  public JpaPersistenceFixture(DataSource source) {
    var factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(source);
    factory.setPackagesToScan("ru.itmo.plugins.quiz.persistence");
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "validate"));
    context = new AnnotationConfigApplicationContext();
    context.registerBean(DataSource.class, () -> source);
    context.registerBean(
        "entityManagerFactory", LocalContainerEntityManagerFactoryBean.class, () -> factory);
    context.registerBean(
        "transactionManager",
        JpaTransactionManager.class,
        () ->
            new JpaTransactionManager(
                context.getBean(jakarta.persistence.EntityManagerFactory.class)));
    context.register(Repositories.class);
    context.refresh();
    transactions = new TransactionTemplate(context.getBean(JpaTransactionManager.class));
    entities = SharedEntityManagerCreator.createSharedEntityManager(factory.getObject());
    templates = context.getBean(QuizTemplateRepository.class);
    clock = context.getBean(PostgresClock.class);
    activations = context.getBean(ActivationRepository.class);
    quizzes = context.getBean(QuizRepository.class);
    questions = context.getBean(QuestionRepository.class);
    options = context.getBean(OptionRepository.class);
    answers = context.getBean(AnswerRepository.class);
    selections = context.getBean(SelectionRepository.class);
    receipts = context.getBean(ReceiptRepository.class);
    cohorts = context.getBean(CohortRepository.class);
    members = context.getBean(MemberRepository.class);
    audit = context.getBean(AuditRepository.class);
    statistics = context.getBean(StatisticsRepository.class);
    streams = context.getBean(StreamRepository.class);
    deadlines = context.getBean(DeadlineRepository.class);
    observation = context.getBean(ru.itmo.plugins.quiz.persistence.ObservationRepository.class);
    authoring = new QuizAuthoringStore(quizzes, questions, options, templates, entities);
    lifecycle =
        new QuizLifecycleRepository(
            quizzes, questions, answers, receipts, activations, audit, clock);
  }

  @Override
  public void close() {
    context.close();
  }
}
