package ru.itmo.plugins.quiz.configuration;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.plugins.quiz.platform.*;
import ru.itmo.plugins.quiz.runtime.SingletonFence;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ControlProperties.class)
public class ActivationConfiguration {
    @Bean(destroyMethod = "close") ActivationCredentialStore activationCredentialStore(QuizProperties properties) {
        return new ActivationCredentialStore(properties.encryption());
    }
    @Bean ActivationService activationService(JdbcTemplate jdbc, TransactionTemplate transactions, ActivationCredentialStore credentials, org.springframework.context.ApplicationEventPublisher publisher) {
        var service = new ActivationService(jdbc, transactions, credentials); service.notifications(publisher::publishEvent); return service;
    }
    @Bean RosterReconciler rosterReconciler(MeetContextClient meet, JdbcTemplate jdbc, TransactionTemplate transactions, SingletonFence fence, org.springframework.context.ApplicationEventPublisher publisher, ru.itmo.plugins.quiz.application.QuizTimers timers) {
        var roster = new RosterReconciler(meet, jdbc, transactions, fence, timers); roster.notifications(publisher::publishEvent); return roster;
    }
    @Bean ActivationSubscriptionRegistry activationSubscriptions(ActivationService activations, SingletonFence fence,
            QuizProperties properties, RosterReconciler roster) {
        return new ActivationSubscriptionRegistry(activations, fence, properties.streamApi(), roster::reconcile);
    }
    @Bean ControlController controlController(ActivationService activations, ActivationSubscriptionRegistry subscriptions) {
        return new ControlController(activations, subscriptions);
    }
    @Bean ControlServer controlServer(ControlProperties properties, ControlController controller, SingletonFence fence) {
        return new ControlServer(properties, controller, fence);
    }
}
