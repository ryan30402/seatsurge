package com.seatsurge.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.seatsurge.TestcontainersConfig;
import com.seatsurge.auth.AuthenticatedUser;
import com.seatsurge.auth.JwtService;
import com.seatsurge.auth.Role;
import com.seatsurge.auth.User;
import com.seatsurge.auth.UserRepository;
import com.seatsurge.catalog.EventDtos.CreateEventRequest;
import com.seatsurge.catalog.EventDtos.SectionSpec;
import com.seatsurge.catalog.EventService;

import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Base for tests that need the whole application against real infrastructure.
 *
 * <p>All subclasses share one Spring context, so the containers start once per build.
 * Tests stay independent without cleaning the database: each one creates its own
 * users and events, and nothing asserts on global counts.
 *
 * <p>Background schedulers are slowed to "never" so a test decides exactly when the
 * expiry reaper or the waiting room runs. The outbox relay keeps running, because the
 * end-to-end test wants events to really travel through Kafka.
 */
@SpringBootTest(properties = {
        "app.demo.seed=false",
        "app.rate-limit.enabled=false",
        "app.expiry.interval=1h",
        "app.waiting-room.tick=1h",
        "app.outbox.poll-interval=200ms",
        // Concurrency tests run more threads than there are pooled connections; let them queue
        // rather than time out on a slow CI runner.
        "spring.datasource.hikari.connection-timeout=20000"
})
@AutoConfigureMockMvc
@Import({ TestcontainersConfig.class, IntegrationTest.ClockOverride.class })
public abstract class IntegrationTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockOverride {

        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }
    }

    /** A signed-in user: enough to call the API as them or to invoke services directly. */
    public record Account(UUID id, String email, String token) {
        public String bearer() {
            return "Bearer " + token;
        }
    }

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected MutableClock clock;

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected EventService eventService;

    @Autowired
    private UserRepository users;

    @Autowired
    private JwtService jwtService;

    @AfterEach
    public void resetClock() {
        clock.reset();
    }

    protected Account newBuyer() {
        return newAccount(Role.USER);
    }

    protected Account newOrganizer() {
        return newAccount(Role.ORGANIZER);
    }

    private Account newAccount(Role role) {
        // Created through the repository rather than the API: bcrypt is deliberately slow,
        // and a concurrency test needs fifty accounts.
        String email = role.name().toLowerCase() + "-" + UUID.randomUUID() + "@test.seatsurge.dev";
        User user = users.save(new User(UUID.randomUUID(), email, "{noop}unused", "Test " + role, role,
                Instant.now()));
        return new Account(user.getId(), email, jwtService.issue(user).value());
    }

    /** One published section named "A" with {@code rows x seatsPerRow} seats at $50, on sale now. */
    protected UUID newEventOnSale(int rows, int seatsPerRow, boolean waitingRoom) {
        Account organizer = newOrganizer();
        AuthenticatedUser asOrganizer = new AuthenticatedUser(organizer.id(), organizer.email(), Role.ORGANIZER);
        Instant now = Clock.systemUTC().instant();
        UUID eventId = eventService.create(asOrganizer, new CreateEventRequest(
                "Test Event " + UUID.randomUUID(), "", "Test Venue",
                now.plus(Duration.ofDays(30)), now.minus(Duration.ofMinutes(1)),
                waitingRoom, 4, List.of(new SectionSpec("A", rows, seatsPerRow, 5000)))).id();
        eventService.publish(eventId, asOrganizer);
        return eventId;
    }

    protected List<Long> seatIds(UUID eventId) {
        return jdbc.sql("SELECT id FROM seats WHERE event_id = :eventId ORDER BY id")
                .param("eventId", eventId)
                .query(Long.class)
                .list();
    }

    protected String seatStatus(long seatId) {
        return jdbc.sql("SELECT status FROM seats WHERE id = :id").param("id", seatId).query(String.class).single();
    }

    protected String orderStatus(UUID orderId) {
        return jdbc.sql("SELECT status FROM orders WHERE id = :id").param("id", orderId).query(String.class).single();
    }

    // ---- HTTP helpers -------------------------------------------------------

    protected MockHttpServletRequestBuilder holdRequest(Account buyer, UUID eventId, String idempotencyKey,
            List<Long> seats) {
        return post("/api/v1/events/{eventId}/holds", eventId)
                .header("Authorization", buyer.bearer())
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"seatIds\":" + seats + "}");
    }

    /** Holds seats through the API and returns the new order's id. */
    protected UUID hold(Account buyer, UUID eventId, List<Long> seats) throws Exception {
        String body = mvc.perform(holdRequest(buyer, eventId, newKey(), seats))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    /** Starts a payment through the API and returns its id. */
    protected UUID startPayment(Account buyer, UUID orderId) throws Exception {
        String body = mvc.perform(post("/api/v1/orders/{orderId}/payments", orderId)
                        .header("Authorization", buyer.bearer()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    /** Asks the mock gateway to report an outcome; returns what the webhook handler did with it. */
    protected String simulatePayment(Account buyer, UUID paymentId, String outcome) throws Exception {
        String body = mvc.perform(post("/api/v1/mock-gateway/payments/{paymentId}/simulate", paymentId)
                        .header("Authorization", buyer.bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"" + outcome + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.result");
    }

    protected String getJson(String url, Account account) throws Exception {
        MockHttpServletRequestBuilder request = get(url);
        if (account != null) {
            request.header("Authorization", account.bearer());
        }
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    protected static String newKey() {
        return "test-" + UUID.randomUUID();
    }
}
