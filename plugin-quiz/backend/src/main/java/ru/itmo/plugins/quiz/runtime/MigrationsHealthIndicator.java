package ru.itmo.plugins.quiz.runtime;

import org.flywaydb.core.Flyway;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

@Component("migrationsHealthIndicator")
public final class MigrationsHealthIndicator implements HealthIndicator {
    private final Flyway flyway;
    public MigrationsHealthIndicator(Flyway flyway) { this.flyway = flyway; }
    @Override public Health health() {
        try {
            return flyway.info().pending().length == 0 && flyway.validateWithResult().validationSuccessful
                    ? Health.up().build() : Health.down().build();
        } catch (RuntimeException exception) {
            return Health.down().build();
        }
    }
}
