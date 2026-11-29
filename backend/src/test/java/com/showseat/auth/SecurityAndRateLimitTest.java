package com.showseat.auth;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.showseat.ratelimit.RateLimitResult;
import com.showseat.ratelimit.RateLimiter;
import com.showseat.support.TestInfra;
import com.showseat.user.AppUser;
import com.showseat.user.Role;
import com.showseat.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP-level checks: who may call what, and how a rate-limited request is answered. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestInfra.class)
class SecurityAndRateLimitTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;

    @MockitoBean RateLimiter limiter; // no Redis needed: we decide what the limiter answers

    @BeforeEach
    void limiterAllowsByDefault() {
        when(limiter.tryConsume(any(), anyInt(), anyDouble())).thenReturn(new RateLimitResult(true, 5, 0));
    }

    @Test
    void anyoneCanBrowseEvents() throws Exception {
        mvc.perform(get("/api/events")).andExpect(status().isOk());
    }

    @Test
    void holdingASeatNeedsLogin() throws Exception {
        mvc.perform(post("/api/seats/1/hold"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Please log in to continue"));
    }

    @Test
    void aNormalUserCannotCreateEventsButAnAdminCan() throws Exception {
        String user = registerAndGetToken();
        String admin = adminToken();
        String body = json.writeValueAsString(java.util.Map.of(
                "name", "Admin Gig", "venue", "Hall", "startsAt", Instant.now().plus(Duration.ofDays(10)).toString(),
                "rows", 2, "seatsPerRow", 3, "price", 100));

        mvc.perform(post("/api/events").header("Authorization", "Bearer " + user)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/events").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalSeats").value(6));
    }

    @Test
    void logoutRevokesTheTokenEvenThoughItHasNotExpired() throws Exception {
        String token = registerAndGetToken();

        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        mvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());

        // Same token, still inside its lifetime, but now refused.
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void invalidRegistrationReturnsFieldErrors() throws Exception {
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"email\":\"nope\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.email").exists())
                .andExpect(jsonPath("$.fieldErrors.password").exists());
    }

    @Test
    void anExhaustedBucketAnswers429WithRetryAfter() throws Exception {
        String token = registerAndGetToken();
        when(limiter.tryConsume(any(), anyInt(), anyDouble())).thenReturn(new RateLimitResult(false, 0, 2500));

        mvc.perform(post("/api/seats/1/hold").header("Authorization", "Bearer " + token))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "3")) // 2.5s rounded up
                .andExpect(jsonPath("$.status").value(429));
    }

    private String registerAndGetToken() throws Exception {
        String email = "u-" + UUID.randomUUID() + "@test.dev";
        String res = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of(
                                "name", "Test", "email", email, "password", "Password1!"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode node = json.readTree(res);
        return node.get("token").asText();
    }

    private String adminToken() throws Exception {
        String email = "admin-" + UUID.randomUUID() + "@test.dev";
        users.save(new AppUser("Admin", email, encoder.encode("Admin@123"), Role.ADMIN, Instant.now()));
        String res = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("email", email, "password", "Admin@123"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("token").asText();
    }
}
