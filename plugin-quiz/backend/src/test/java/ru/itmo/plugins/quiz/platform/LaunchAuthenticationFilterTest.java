package ru.itmo.plugins.quiz.platform;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class LaunchAuthenticationFilterTest {
    static final UUID ID = UUID.randomUUID();
    static final String PATH = "/api/v1/activations/" + ID + "/probe";
    @RestController static class Probe {
        @GetMapping("/api/v1/activations/{id}/probe") Object probe() {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            assertNull(auth.getCredentials());
            return auth.getAuthorities().stream().map(a -> a.getAuthority()).toList();
        }
    }
    @Test void verifiesEveryRequestAndNeverTrustsClientRolesOrRetainsCredentials() throws Exception {
        var client = mock(MeetContextClient.class);
        var moderator = new LaunchPrincipal(ID, "call", "room", "subject", "quiz", "participant", "moderator",
                List.of("quiz:read", "quiz:manage"), Instant.now().plusSeconds(120), true);
        var speaker = new LaunchPrincipal(ID, "call", "room", "subject", "quiz", "participant", "speaker",
                List.of("quiz:read"), Instant.now().plusSeconds(120), true);
        when(client.verify("a".repeat(43), ID)).thenReturn(moderator, speaker);
        var activations = mock(ActivationService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new Probe()).addFilters(new LaunchAuthenticationFilter(client, activations)).build();
        mvc.perform(get(PATH).header("Authorization", "Bearer " + "a".repeat(43)))
                .andExpect(status().isOk()).andExpect(content().string("[\"quiz:read\",\"quiz:manage\"]"));
        mvc.perform(get(PATH).header("Authorization", "Bearer " + "a".repeat(43)).header("role", "moderator"))
                .andExpect(status().isOk()).andExpect(content().string("[\"quiz:read\"]"));
        verify(client, times(2)).verify("a".repeat(43), ID);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        mvc.perform(get(PATH + "?accessToken=" + "a".repeat(43)))
                .andExpect(status().isUnauthorized());
        for (int status : new int[]{401, 403, 404, 503}) {
            doThrow(new MeetContextClient.VerificationFailure(status)).when(client).verify("a".repeat(43), ID);
            mvc.perform(get(PATH).header("Authorization", "Bearer " + "a".repeat(43)))
                    .andExpect(status().is(status)).andExpect(content().contentType("application/problem+json"))
                    .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("a".repeat(43)))));
        }
    }
}
