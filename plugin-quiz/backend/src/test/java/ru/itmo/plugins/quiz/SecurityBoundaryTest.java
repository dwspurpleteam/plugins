package ru.itmo.plugins.quiz;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import ru.itmo.plugins.quiz.configuration.SecurityConfiguration;

class SecurityBoundaryTest {
  @Configuration(proxyBeanMethods = false)
  @EnableWebMvc
  @EnableWebSecurity
  @Import(SecurityConfiguration.class)
  static class Config {}

  @Test
  void businessControlAndActuatorRemainClosedWithoutTrustedAuthentication() throws Exception {
    try (var context = new AnnotationConfigWebApplicationContext()) {
      context.setServletContext(new MockServletContext());
      context.register(Config.class);
      context.refresh();
      var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
      for (String path :
          new String[] {"/api/v1/activations/a/state", "/control", "/actuator/env"}) {
        mvc.perform(get(path).header("Origin", "null").requestAttr("correlationId", "test-request"))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentType("application/problem+json"))
            .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"))
            .andExpect(jsonPath("$.requestId").value("test-request"))
            .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
      }
      mvc.perform(
              post("/control")
                  .contentType("application/json")
                  .content("{\"activationSecret\":\"DO_NOT_ECHO\"}")
                  .requestAttr("correlationId", "test"))
          .andExpect(status().isUnauthorized())
          .andExpect(
              content()
                  .string(
                      org.hamcrest.Matchers.not(
                          org.hamcrest.Matchers.containsString("DO_NOT_ECHO"))));
      mvc.perform(get("/actuator/health"))
          .andExpect(status().isNotFound()); // Permitted by security, no test health controller.
            mvc.perform(
              get(
                  "/index.html")) // No resource in this MVC fixture; assert the real security headers.
                    .andExpect(header().doesNotExist("X-Frame-Options"))
          .andExpect(header().string("Content-Security-Policy", "frame-ancestors 'self'"));
    }
  }
}
