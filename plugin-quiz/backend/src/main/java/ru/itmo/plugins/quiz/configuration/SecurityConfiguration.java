package ru.itmo.plugins.quiz.configuration;

import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import ru.itmo.plugins.quiz.platform.LaunchAuthenticationFilter;
import ru.itmo.plugins.quiz.web.Problems;

@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {
  @Bean
  SecurityFilterChain security(
      HttpSecurity http,
      ObjectProvider<QuizProperties> properties,
      ObjectProvider<LaunchAuthenticationFilter> filters,
      ObjectProvider<ru.itmo.plugins.quiz.web.PrincipalRateLimitFilter> limits)
      throws Exception {
    var filter = filters.getIfAvailable();
    if (filter != null) {
      http.addFilterBefore(filter, AnonymousAuthenticationFilter.class);
      var limiter = limits.getIfAvailable();
      if (limiter != null) http.addFilterAfter(limiter, LaunchAuthenticationFilter.class);
    }
    var cors = new CorsConfiguration();
    cors.setAllowedOrigins(java.util.List.of("null"));
    cors.setAllowCredentials(false);
    cors.setAllowedMethods(java.util.List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
    cors.setAllowedHeaders(java.util.List.of("Authorization", "Content-Type"));
    cors.setExposedHeaders(java.util.List.of("X-Correlation-ID"));
    cors.setMaxAge(300L);
    var assets = new CorsConfiguration(cors);
    properties.ifAvailable(
        settings -> {
          var url = settings.host().apiBaseUrl();
          assets.setAllowedOrigins(java.util.List.of("null", url.getScheme() + "://" + url.getRawAuthority()));
        });

    CorsConfigurationSource source =
        request -> {
          String path = request.getRequestURI();
          if (path.matches("/assets/[A-Za-z0-9_.-]+")) {
            return HttpMethod.GET.matches(request.getMethod()) ? assets : cors;
          }
          return path.matches(
                  "/api/v1/activations/[0-9a-fA-F-]{36}(?:/.*)?|/|/index\\.html|/web-platforms\\.json")
              ? cors
              : null;
        };
    http.cors(config -> config.configurationSource(source));
    return http
                // Packaged UI is embedded by Meet on the same trusted public origin.
                // DENY prevents even the initial document from requesting secure bootstrap.
                .headers(
            headers ->
                headers
                    .frameOptions(frame -> frame.disable())
                    .contentSecurityPolicy(csp -> csp.policyDirectives("frame-ancestors 'self'")))
        .csrf(
            csrf ->
                csrf
                    .disable()) // No cookie/session authentication; Bearer-only requests, never cookie/session credentials.
                .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .requestCache(cache -> cache.disable())
        .authorizeHttpRequests(
            authorize ->
                authorize
                    .requestMatchers(
                        request ->
                            request.getDispatcherType() == jakarta.servlet.DispatcherType.ASYNC
                                && Boolean.TRUE.equals(request.getAttribute("quizStreamAuthorized"))
                                && request
                                    .getRequestURI()
                                    .matches("/api/v1/activations/[0-9a-fA-F-]{36}/events"))
                    .permitAll()
                    .requestMatchers(
                        HttpMethod.GET, "/", "/index.html", "/assets/*", "/web-platforms.json")
                    .permitAll()
                    .requestMatchers(
                        HttpMethod.GET,
                        "/actuator/health",
                        "/actuator/health/liveness",
                        "/actuator/health/readiness")
                    .permitAll()
                    .requestMatchers(
                        HttpMethod.GET,
                        "/api/v1/activations/*/quizzes/*/definition",
                        "/api/v1/activations/*/quizzes/*/export",
                        "/api/v1/activations/*/library/templates",
                        "/api/v1/activations/*/library/templates/*",
                        "/api/v1/activations/*/library/templates/*/export")
                    .hasAuthority("quiz:manage")
                    .requestMatchers(
                        HttpMethod.POST,
                        "/api/v1/activations/*/quizzes",
                        "/api/v1/activations/*/quizzes/*/ready",
                        "/api/v1/activations/*/quiz/validate",
                        "/api/v1/activations/*/library/templates",
                        "/api/v1/activations/*/library/templates/*/delete")
                    .hasAuthority("quiz:manage")
                    .requestMatchers(
                        HttpMethod.PUT,
                        "/api/v1/activations/*/quizzes/*/definition",
                        "/api/v1/activations/*/library/templates/*")
                    .hasAuthority("quiz:manage")
                    .requestMatchers(HttpMethod.POST, "/api/v1/activations/*/commands")
                    .hasAuthority("quiz:manage")
                    .requestMatchers(HttpMethod.POST, "/api/v1/activations/*/answers")
                    .hasAuthority("quiz:answer")
                    .requestMatchers(
                        HttpMethod.GET,
                        "/api/v1/activations/*/state",
                        "/api/v1/activations/*/events",
                        "/api/v1/activations/*/quizzes/*/feedback-history",
                        "/api/v1/activations/*/quizzes/*/results")
                    .hasAuthority("quiz:read")
                    .anyRequest()
                    .denyAll())
        .exceptionHandling(
            errors ->
                errors
                    .authenticationEntryPoint(
                        (request, response, exception) ->
                            Problems.write(
                                response,
                                401,
                                "AUTHENTICATION_REQUIRED",
                                (String) request.getAttribute("correlationId")))
                    .accessDeniedHandler(
                        (request, response, exception) ->
                            Problems.write(
                                response,
                                403,
                                "ACCESS_DENIED",
                                (String) request.getAttribute("correlationId"))))
        .build();
  }
}
