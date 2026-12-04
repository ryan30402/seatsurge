package com.seatsurge.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.seatsurge.support.IntegrationTest;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

class SecurityTest extends IntegrationTest {

    @Test
    void registrationIssuesATokenThatAuthenticatesLaterRequests() throws Exception {
        String email = "new-" + UUID.randomUUID() + "@test.seatsurge.dev";

        String registered = mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(email, "correct-horse-battery", "Ada")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.user.role").value("USER"))
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(registered, "$.accessToken");

        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.displayName").value("Ada"));
    }

    @Test
    void loginAcceptsTheRightPasswordAndRejectsTheWrongOneWithoutSayingWhich() throws Exception {
        String email = "login-" + UUID.randomUUID() + "@test.seatsurge.dev";
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(credentials(email, "correct-horse-battery", "Ada"))).andExpect(status().isCreated());

        // Email matching is case-insensitive.
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(login(email.toUpperCase(), "correct-horse-battery")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());

        // Wrong password and unknown account produce the same response.
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(login(email, "wrong-password")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid email or password"));
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(login("nobody-" + UUID.randomUUID() + "@test.seatsurge.dev", "wrong-password")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid email or password"));
    }

    @Test
    void registrationValidatesInputAndRefusesDuplicateEmails() throws Exception {
        String email = "dup-" + UUID.randomUUID() + "@test.seatsurge.dev";

        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(credentials("not-an-email", "short", "")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.email").exists())
                .andExpect(jsonPath("$.errors.password").exists())
                .andExpect(jsonPath("$.errors.displayName").exists());

        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(credentials(email, "correct-horse-battery", "Ada"))).andExpect(status().isCreated());
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(email, "correct-horse-battery", "Ada")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
    }

    @Test
    void browsingIsPublicButBuyingRequiresAValidToken() throws Exception {
        UUID eventId = newEventOnSale(1, 1, false);

        mvc.perform(get("/api/v1/events")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/events/{eventId}/seats", eventId)).andExpect(status().isOk());

        mvc.perform(get("/api/v1/orders")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/events/{eventId}/holds", eventId)
                        .header("Idempotency-Key", newKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seatIds\":" + seatIds(eventId) + "}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/orders").header("Authorization", "Bearer not.a.token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void theBackOfficeIsClosedToOrdinaryBuyers() throws Exception {
        mvc.perform(get("/api/v1/admin/events").header("Authorization", newBuyer().bearer()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/events").header("Authorization", newOrganizer().bearer()))
                .andExpect(status().isOk());
    }

    @Test
    void aDraftEventIsInvisibleToThePublic() throws Exception {
        Account organizer = newOrganizer();
        String created = mvc.perform(post("/api/v1/admin/events")
                        .header("Authorization", organizer.bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Unannounced Show",
                                  "venue": "Somewhere",
                                  "startsAt": "2099-06-01T19:00:00Z",
                                  "salesStartAt": "2099-01-01T10:00:00Z",
                                  "sections": [{"name": "Floor", "rows": 2, "seatsPerRow": 3, "priceCents": 4500}]
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn().getResponse().getContentAsString();
        String eventId = JsonPath.read(created, "$.id");

        mvc.perform(get("/api/v1/events/{eventId}", eventId)).andExpect(status().isNotFound());

        mvc.perform(post("/api/v1/admin/events/{eventId}/publish", eventId)
                        .header("Authorization", organizer.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ON_SALE"));
        mvc.perform(get("/api/v1/events/{eventId}", eventId)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/events/{eventId}/stats", eventId).header("Authorization", organizer.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(6));
    }

    private static String credentials(String email, String password, String displayName) {
        return "{\"email\":\"%s\",\"password\":\"%s\",\"displayName\":\"%s\"}".formatted(email, password, displayName);
    }

    private static String login(String email, String password) {
        return "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password);
    }
}
