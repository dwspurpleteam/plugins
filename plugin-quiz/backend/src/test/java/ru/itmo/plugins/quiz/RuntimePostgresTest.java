package ru.itmo.plugins.quiz;

import static org.assertj.core.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Base64;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ru.itmo.plugins.quiz.configuration.SecretFiles;
import ru.itmo.plugins.quiz.runtime.SingletonFence;

@Tag("postgres")
class RuntimePostgresTest {
    @TempDir Path temp;

    @Test void migrationsLeastPrivilegeHealthSecurityAndSingletonLoss() throws Exception {
        // REQ-024/027, DEC-02: no H2 substitution and no skipped test when Docker is unavailable.
        try (var postgres = new PostgreSQLContainer("postgres:17.7-alpine")) {
            postgres.start();
            try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var statement = connection.createStatement()) {
                statement.execute("CREATE ROLE quiz_app LOGIN PASSWORD 'test-only-password'");
                statement.execute("GRANT CONNECT ON DATABASE " + postgres.getDatabaseName() + " TO quiz_app");
                statement.execute("GRANT USAGE ON SCHEMA public TO quiz_app");
                statement.execute("ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO quiz_app");
            }
            Path serviceKey = temp.resolve("service");
            Path key = temp.resolve("key");
            Files.writeString(serviceKey, "k".repeat(43));
            Files.writeString(key, Base64.getEncoder().encodeToString(new byte[32]));
            String[] args = {
                    "--server.port=0", "--spring.datasource.url=" + postgres.getJdbcUrl(),
                    "--spring.datasource.username=quiz_app", "--spring.datasource.password=test-only-password",
                    "--spring.flyway.user=" + postgres.getUsername(), "--spring.flyway.password=" + postgres.getPassword(),
                    "--quiz.host.api-base-url=https://calls.vareonix.cc/apps/plugin-quiz/api/v1", "--quiz.host.base-url=https://meet.invalid", "--quiz.host.service-key-file=" + serviceKey,
                    "--quiz.stream-api.target=stream.invalid:443", "--quiz.encryption.key-files.primary=" + key
            };
            try (var context = SpringApplication.run(PluginQuizApplication.class, args)) {
                int port = ((WebServerApplicationContext) context).getWebServer().getPort();
                try (var http = HttpClient.newHttpClient()) {
                    assertThat(get(http, port, "/actuator/health/readiness").statusCode()).isEqualTo(200);
                    var health = get(http, port, "/actuator/health");
                    var healthJson = tools.jackson.databind.json.JsonMapper.builder().build().readTree(health.body());
                    assertThat(healthJson.get("status").asString()).isEqualTo("UP");
                    assertThat(healthJson.has("components")).isFalse();
                    assertThat(healthJson.has("details")).isFalse();
                    assertThat(health.headers().firstValue("Cache-Control")).contains("no-store");
                    assertThat(health.headers().firstValue("X-Correlation-ID")).isPresent();
                    assertThatThrownBy(() -> SpringApplication.run(PluginQuizApplication.class, args))
                            .hasRootCauseMessage("Another Quiz backend owns the singleton fence");
                    for (String path : new String[]{"/control", "/api/v1/activations/anything/state", "/actuator/env"}) {
                        var denied = get(http, port, path);
                        assertThat(denied.statusCode()).isIn(401, 403);
                        assertThat(denied.body()).contains("requestId", "AUTHENTICATION_REQUIRED");
                        assertThat(denied.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
                    }
                    var database = context.getBean(DataSourceProperties.class);
                    var second = new SingletonFence(database, context.getBean(SecretFiles.class));
                    assertThatThrownBy(second::start).hasMessage("Cannot acquire Quiz singleton fence");
                    assertThat(second.isRunning()).isFalse();
                    try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), "quiz_app", "test-only-password");
                         var statement = connection.createStatement()) {
                        assertThat(statement.executeQuery("SELECT count(*) FROM runtime_schema").next()).isTrue();
                        assertThatThrownBy(() -> statement.execute("CREATE TABLE forbidden (id integer)"))
                                .isInstanceOf(java.sql.SQLException.class);
                    }
                    // Simulate server-side loss of the dedicated lock connection, not a graceful release.
                    try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                         var statement = connection.createStatement()) {
                        statement.execute("SELECT pg_terminate_backend(pid) FROM pg_locks WHERE locktype='advisory' AND granted");
                    }
                    org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(6)).untilAsserted(() ->
                            assertThat(get(http, port, "/actuator/health/readiness").statusCode()).isEqualTo(503));
                    assertThat(get(http, port, "/").statusCode()).isEqualTo(503);
                    // A fresh instance may now acquire the lock; the old one never rejoins automatically.
                    second.start();
                    second.stop();
                }
            }
            // Same database, Flyway validates existing migration and starts again.
            try (var restarted = SpringApplication.run(PluginQuizApplication.class, args)) {
                assertThat(restarted.getBean(SingletonFence.class).isRunning()).isTrue();
            }
        }
    }

    private HttpResponse<String> get(HttpClient http, int port, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Origin", "null").GET().build(), HttpResponse.BodyHandlers.ofString());
    }
}
