package ru.itmo.plugins.quiz.domain;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import ru.itmo.plugins.quiz.application.*;
import ru.itmo.plugins.quiz.configuration.SecurityConfiguration;
import ru.itmo.plugins.quiz.platform.*;
import ru.itmo.plugins.quiz.web.*;

class AuthoringSecurityTest {
  @Configuration(proxyBeanMethods = false)
  @EnableWebMvc
  @EnableWebSecurity
  @Import({SecurityConfiguration.class, AuthoringController.class, ApiErrors.class})
  static class Config {
    @Bean
    MeetContextClient meet() {
      return mock(MeetContextClient.class);
    }

    @Bean
    ActivationService activations() {
      return mock(ActivationService.class);
    }

    @Bean
    QuizAuthoringService quizzes() {
      return mock(QuizAuthoringService.class);
    }

    @Bean
    TemplateService templates() {
      return mock(TemplateService.class);
    }

    @Bean
    LaunchAuthenticationFilter filter(MeetContextClient meet, ActivationService activations) {
      var fence = mock(ru.itmo.plugins.quiz.runtime.SingletonFence.class);
      when(fence.isRunning()).thenReturn(true);
      return new LaunchAuthenticationFilter(meet, activations, fence);
    }
  }

  @Test
  void invalidDefinitionReturnsOnlySafeFieldMetadata() throws Exception {
    try (var context = new AnnotationConfigWebApplicationContext()) {
      context.setServletContext(new MockServletContext());
      context.register(Config.class);
      context.refresh();
      var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
      UUID activation = UUID.randomUUID();
      var principal =
          new LaunchPrincipal(
              activation,
              "call",
              "room",
              "subject",
              "quiz",
              "device",
              "moderator",
              List.of("quiz:read", "quiz:manage"),
              Instant.now().plusSeconds(120),
              true);
      when(context.getBean(MeetContextClient.class).verify("a".repeat(43), activation))
          .thenReturn(principal);
      when(context.getBean(QuizAuthoringService.class).create(eq(principal), anyMap()))
          .thenThrow(new DefinitionParser.InvalidDefinition("options"));
      mvc.perform(
              post("/api/v1/activations/" + activation + "/quizzes")
                  .header("Authorization", "Bearer " + "a".repeat(43))
                  .contentType("application/json")
                  .content("{\"definition\":\"PRIVATE_SENTINEL\"}"))
          .andExpect(status().isUnprocessableEntity())
          .andExpect(jsonPath("$.fieldErrors[0].path").value("options"))
          .andExpect(jsonPath("$.code").value("INVALID_DEFINITION"))
          .andExpect(jsonPath("$.retryable").value(false))
          .andExpect(
              content()
                  .string(
                      org.hamcrest.Matchers.not(
                          org.hamcrest.Matchers.containsString("PRIVATE_SENTINEL"))));
    }
  }

  @Test
  void onlyCurrentModeratorCanReadKeysAndUnimplementedEndpointsRemainDenied() throws Exception {
    try (var context = new AnnotationConfigWebApplicationContext()) {
      context.setServletContext(new MockServletContext());
      context.register(Config.class);
      context.refresh();
      var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
      UUID id = UUID.randomUUID(), quiz = UUID.randomUUID();
      String path = "/api/v1/activations/" + id;
      var meet = context.getBean(MeetContextClient.class);
      var service = context.getBean(QuizAuthoringService.class);
      var moderator =
          new LaunchPrincipal(
              id,
              "call",
              "room",
              "subject",
              "quiz",
              "participant",
              "moderator",
              List.of("quiz:read", "quiz:manage"),
              Instant.now().plusSeconds(120),
              true);
      var speaker =
          new LaunchPrincipal(
              id,
              "call",
              "room",
              "subject",
              "quiz",
              "participant",
              "speaker",
              List.of("quiz:read", "quiz:answer"),
              Instant.now().plusSeconds(120),
              true);
      when(meet.verify("a".repeat(43), id)).thenReturn(moderator, speaker, speaker);
      when(service.definition(moderator, quiz))
          .thenReturn(
              Map.of(
                  "definition",
                  Map.of("title", "KEY_SENTINEL", "questions", List.of()),
                  "controlVersion",
                  0,
                  "stateVersion",
                  0));
      mvc.perform(
              get(path + "/quizzes/" + quiz + "/definition")
                  .header("Authorization", "Bearer " + "a".repeat(43))
                  .header("Origin", "null"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.definition.title").value("KEY_SENTINEL"))
          .andExpect(header().string("Access-Control-Allow-Origin", "null"))
          .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
      mvc.perform(
              get(path + "/quizzes/" + quiz + "/definition")
                  .header("Authorization", "Bearer " + "a".repeat(43))
                  .header("role", "moderator"))
          .andExpect(status().isForbidden())
          .andExpect(
              content()
                  .string(
                      org.hamcrest.Matchers.not(
                          org.hamcrest.Matchers.containsString("KEY_SENTINEL"))));
      mvc.perform(get(path + "/undeclared").header("Authorization", "Bearer " + "a".repeat(43)))
          .andExpect(status().isForbidden());
      mvc.perform(
              get(path + "/quizzes/" + quiz + "/definition")
                  .queryParam("accessToken", "a".repeat(43)))
          .andExpect(status().isUnauthorized());
      verify(meet, times(3)).verify("a".repeat(43), id);
      verify(service, times(1)).definition(moderator, quiz);
    }
  }
}
