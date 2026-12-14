package ru.itmo.plugins.quiz;

import jakarta.persistence.EntityManager;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.plugins.quiz.persistence.OptionRepository;
import ru.itmo.plugins.quiz.persistence.PostgresClock;
import ru.itmo.plugins.quiz.persistence.QuestionRepository;
import ru.itmo.plugins.quiz.persistence.QuizAuthoringStore;
import ru.itmo.plugins.quiz.persistence.QuizRepository;
import ru.itmo.plugins.quiz.persistence.QuizTemplateRepository;

/** Uses the same JPA transaction manager for ORM and test JDBC assertions. */
public final class JpaPersistenceFixture implements AutoCloseable {
  private final LocalContainerEntityManagerFactoryBean factory;
  public final EntityManager entities;
  public final TransactionTemplate transactions;
  public final QuizTemplateRepository templates;
  public final PostgresClock clock;
  public final QuizAuthoringStore authoring;

  public JpaPersistenceFixture(DataSource source) {
    factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(source);
    factory.setPackagesToScan("ru.itmo.plugins.quiz.persistence");
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "validate"));
    factory.afterPropertiesSet();
    var manager = new JpaTransactionManager(factory.getObject());
    transactions = new TransactionTemplate(manager);
    entities = SharedEntityManagerCreator.createSharedEntityManager(factory.getObject());
    var repositories = new JpaRepositoryFactory(entities);
    templates = repositories.getRepository(QuizTemplateRepository.class);
    clock = repositories.getRepository(PostgresClock.class);
    authoring =
        new QuizAuthoringStore(
            repositories.getRepository(QuizRepository.class),
            repositories.getRepository(QuestionRepository.class),
            repositories.getRepository(OptionRepository.class),
            templates,
            entities);
  }

  @Override
  public void close() {
    factory.destroy();
  }
}
