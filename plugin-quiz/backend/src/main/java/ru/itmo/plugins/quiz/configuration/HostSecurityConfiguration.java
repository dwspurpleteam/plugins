package ru.itmo.plugins.quiz.configuration;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.itmo.plugins.quiz.platform.LaunchAuthenticationFilter;
import ru.itmo.plugins.quiz.platform.MeetContextClient;

@Configuration(proxyBeanMethods = false)
public class HostSecurityConfiguration {
  @Bean(destroyMethod = "close")
  MeetContextClient meetContextClient(QuizProperties properties, MeterRegistry metrics) {
    return new MeetContextClient(properties.host(), metrics);
  }

  @Bean
  LaunchAuthenticationFilter launchAuthenticationFilter(
      MeetContextClient meet,
      ru.itmo.plugins.quiz.platform.ActivationService activations,
      ru.itmo.plugins.quiz.runtime.SingletonFence fence) {
    return new LaunchAuthenticationFilter(meet, activations, fence);
  }

  @Bean
  FilterRegistrationBean<LaunchAuthenticationFilter> launchFilterRegistration(
      LaunchAuthenticationFilter filter) {
    var registration = new FilterRegistrationBean<>(filter);
    registration.setEnabled(false); // The filter belongs only inside Spring Security.
        return registration;
  }

  @Bean(destroyMethod = "close")
  ru.itmo.plugins.quiz.web.PrincipalRateLimitFilter principalRateLimitFilter(
      MeterRegistry metrics) {
    return new ru.itmo.plugins.quiz.web.PrincipalRateLimitFilter(metrics);
  }

  @Bean
  FilterRegistrationBean<ru.itmo.plugins.quiz.web.PrincipalRateLimitFilter> rateFilterRegistration(
      ru.itmo.plugins.quiz.web.PrincipalRateLimitFilter filter) {
    var registration = new FilterRegistrationBean<>(filter);
    registration.setEnabled(false);
    return registration;
  }
}
