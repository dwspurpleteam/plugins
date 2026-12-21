package ru.itmo.plugins.quiz.platform;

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

class LaunchCorsTest {
  @Configuration(proxyBeanMethods = false)
  @EnableWebMvc
  @EnableWebSecurity
  @Import(SecurityConfiguration.class)
  static class Config {}

  @Test
  void onlyOpaqueOriginCanPreflightApiAndUnimplementedEndpointsStayClosed() throws Exception {
    try (var context = new AnnotationConfigWebApplicationContext()) {
      context.setServletContext(new MockServletContext());
      context.register(Config.class);
      context.refresh();
      var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
      String path = "/api/v1/activations/799f032c-0260-4b80-b9ad-7b05ab39a2cb/state";
      mvc.perform(
              options(path)
                  .header("Origin", "null")
                  .header("Access-Control-Request-Method", "GET")
                  .header("Access-Control-Request-Headers", "Authorization,Content-Type"))
          .andExpect(status().isOk())
          .andExpect(header().string("Access-Control-Allow-Origin", "null"))
          .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
      mvc.perform(
              options(path)
                  .header("Origin", "https://evil.example")
                  .header("Access-Control-Request-Method", "GET"))
          .andExpect(status().isForbidden())
          .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
      mvc.perform(get(path).header("Origin", "null").requestAttr("correlationId", "test"))
          .andExpect(status().isUnauthorized());
      mvc.perform(get("/assets/test.js").header("Origin", "null"))
          .andExpect(status().isNotFound())
          .andExpect(header().string("Access-Control-Allow-Origin", "null"));
      mvc.perform(get("/assets/test.js").header("Origin", "https://evil.example"))
          .andExpect(status().isForbidden());
      mvc.perform(
              post("/assets/test.js").header("Origin", "null").requestAttr("correlationId", "test"))
          .andExpect(status().isUnauthorized());
      mvc.perform(post("/control").header("Origin", "null").requestAttr("correlationId", "test"))
          .andExpect(status().isUnauthorized())
          .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
  }
}
