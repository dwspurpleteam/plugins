package ru.itmo.plugins.quiz.runtime;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import ru.itmo.plugins.quiz.configuration.SecretFiles;

/** Session lock uses a dedicated physical connection, never a borrowed pool connection. */
@Component("singletonHealthIndicator")
public final class SingletonFence implements SmartLifecycle, HealthIndicator {
    // Stable across releases and instances; a separate database is required for each Quiz deployment.
    private static final long LOCK_KEY = 0x5155495A00000001L;
    private final DataSourceProperties database;
    private Connection connection;
    private ScheduledExecutorService monitor;
    private volatile boolean running;

    public SingletonFence(DataSourceProperties database, SecretFiles secrets) {
        this.database = database;
    }

    @Override
    public synchronized void start() {
        if (running) return;
        try {
            var settings = new java.util.Properties();
            settings.setProperty("user", database.determineUsername());
            settings.setProperty("password", database.determinePassword());
            settings.setProperty("connectTimeout", "2");
            settings.setProperty("socketTimeout", "2");
            connection = DriverManager.getConnection(database.determineUrl(), settings);
            connection.setNetworkTimeout(Runnable::run, 2000);
            try (var statement = connection.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
                statement.setLong(1, LOCK_KEY);
                try (var result = statement.executeQuery()) {
                    if (!result.next() || !result.getBoolean(1)) {
                        throw new IllegalStateException("Another Quiz backend owns the singleton fence");
                    }
                }
            }
            running = true;
            monitor = Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().daemon().name("quiz-fence").factory());
            monitor.scheduleWithFixedDelay(this::checkConnection, 1, 1, TimeUnit.SECONDS);
        } catch (SQLException | RuntimeException exception) {
            stop();
            throw new IllegalStateException("Cannot acquire Quiz singleton fence", exception);
        }
    }

    private synchronized void checkConnection() {
        try {
            if (connection == null || !connection.isValid(2)) stop();
        } catch (SQLException exception) {
            stop();
        }
    }

    @Override
    public synchronized void stop() {
        running = false;
        if (monitor != null) monitor.shutdownNow();
        if (connection != null) {
            try { connection.close(); } catch (SQLException ignored) { /* Already fenced; never reconnect silently. */ }
            connection = null;
        }
    }

    @Override public boolean isRunning() { return running; }
    @Override public int getPhase() { return Integer.MIN_VALUE; }
    @Override public Health health() { return running ? Health.up().build() : Health.down().build(); }
}
