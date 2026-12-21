package ru.itmo.plugins.quiz.runtime;

/** Container probe needs only the JRE, keeping the runtime image free of package-manager additions. */
public final class HealthProbe {
  private HealthProbe() {}

  public static void main(String[] args) {
    try (var http =
        java.net.http.HttpClient.newBuilder()
            .connectTimeout(java.time.Duration.ofSeconds(2))
            .build()) {
      String port = System.getenv().getOrDefault("SERVER_PORT", "8081");
      var request =
          java.net.http.HttpRequest.newBuilder(
                  java.net.URI.create("http://127.0.0.1:" + port + "/actuator/health/readiness"))
              .timeout(java.time.Duration.ofSeconds(3))
              .GET()
              .build();
      if (http.send(request, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode()
          == 200) return;
    } catch (Exception unavailable) {/* Probe emits no configuration, credentials or response body. */}
    System.exit(1);
  }
}
