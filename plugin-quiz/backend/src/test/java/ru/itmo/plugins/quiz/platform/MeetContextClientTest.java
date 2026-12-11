package ru.itmo.plugins.quiz.platform;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.itmo.plugins.quiz.configuration.QuizProperties;
import tools.jackson.databind.json.JsonMapper;

class MeetContextClientTest {
    @TempDir Path temp;
    @Test void verifiesEveryTimeAndUsesOnlyScopedHeaderWithSafeFailures() throws Exception {
        var key = temp.resolve("key"); Files.writeString(key, "k".repeat(43));
        var host = new QuizProperties.Host(URI.create("https://meet.example/meet"), key, Duration.ofSeconds(1), Duration.ofSeconds(2));
        var http = mock(HttpClient.class);
        @SuppressWarnings("unchecked") HttpResponse<String> response = mock(HttpResponse.class);
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        var id = UUID.randomUUID();
        var principal = new LaunchPrincipal(id, "RM_call", "room", "subject", "quiz", "participant", "speaker",
                List.of("quiz:read", "quiz:answer"), Instant.now().plusSeconds(120), true);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(JsonMapper.builder().build().writeValueAsString(principal));
        var metrics = new SimpleMeterRegistry();
        var client = new MeetContextClient(host, metrics, http);
        assertEquals(principal, client.verify("a".repeat(43), id));
        assertEquals(principal, client.verify("a".repeat(43), id));
        var capture = org.mockito.ArgumentCaptor.forClass(HttpRequest.class);
        verify(http, times(2)).send(capture.capture(), any(HttpResponse.BodyHandler.class));
        assertEquals("https://meet.example/meet/internal-api/v1/plugins/quiz/context/verify", capture.getValue().uri().toString());
        assertEquals("k".repeat(43), capture.getValue().headers().firstValue("X-Quiz-Service-Key").orElseThrow());
        when(response.statusCode()).thenReturn(403);
        assertEquals(403, assertThrows(MeetContextClient.VerificationFailure.class, () -> client.verify("a".repeat(43), id)).status());
        when(response.statusCode()).thenReturn(500);
        assertEquals(503, assertThrows(MeetContextClient.VerificationFailure.class, () -> client.verify("a".repeat(43), id)).status());
        when(response.statusCode()).thenReturn(200); when(response.body()).thenReturn("secret malformed response");
        var failure = assertThrows(MeetContextClient.VerificationFailure.class, () -> client.verify("a".repeat(43), id));
        assertFalse(failure.toString().contains("secret"));
        assertEquals(5, metrics.find("quiz.host.verify.requests").counters().stream().mapToDouble(c -> c.count()).sum());
    }
}
