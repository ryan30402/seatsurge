package com.seatsurge.demo;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.seatsurge.auth.AuthenticatedUser;
import com.seatsurge.auth.Role;
import com.seatsurge.auth.User;
import com.seatsurge.auth.UserRepository;
import com.seatsurge.catalog.EventDtos.CreateEventRequest;
import com.seatsurge.catalog.EventDtos.SectionSpec;
import com.seatsurge.catalog.EventService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Creates two accounts and three events on first start so the app is usable straight
 * after {@code docker compose up}. Only active when {@code app.demo.seed=true}; the
 * production profile turns it off.
 */
@Component
@ConditionalOnProperty(prefix = "app.demo", name = "seed", havingValue = "true")
public class DemoDataSeeder implements ApplicationRunner {

    public static final String ORGANIZER_EMAIL = "organizer@seatsurge.dev";
    public static final String ORGANIZER_PASSWORD = "organizer123";
    public static final String BUYER_EMAIL = "buyer@seatsurge.dev";
    public static final String BUYER_PASSWORD = "buyer12345";

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final EventService eventService;
    private final Clock clock;

    public DemoDataSeeder(UserRepository users, PasswordEncoder passwordEncoder, EventService eventService,
            Clock clock) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.eventService = eventService;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (users.findByEmail(ORGANIZER_EMAIL).isPresent()) {
            return;
        }
        Instant now = clock.instant();
        User organizer = users.save(new User(UUID.randomUUID(), ORGANIZER_EMAIL,
                passwordEncoder.encode(ORGANIZER_PASSWORD), "Demo Organizer", Role.ORGANIZER, now));
        users.save(new User(UUID.randomUUID(), BUYER_EMAIL,
                passwordEncoder.encode(BUYER_PASSWORD), "Demo Buyer", Role.USER, now));
        AuthenticatedUser asOrganizer = new AuthenticatedUser(organizer.getId(), organizer.getEmail(), Role.ORGANIZER);

        publish(asOrganizer, new CreateEventRequest(
                "The Midnight Owls: Lanterns Tour",
                "An intimate club night. No waiting room; seats go straight on sale.",
                "Riverside Hall",
                now.plus(Duration.ofDays(30)),
                now.minus(Duration.ofHours(1)),
                false,
                4,
                List.of(new SectionSpec("Floor", 6, 12, 8500), new SectionSpec("Balcony", 4, 14, 5500))));

        publish(asOrganizer, new CreateEventRequest(
                "Northern Lights Arena Finale",
                "The high-demand show. Buyers queue in the waiting room and are admitted in batches.",
                "Harbour Arena",
                now.plus(Duration.ofDays(45)),
                now.minus(Duration.ofHours(1)),
                true,
                4,
                List.of(new SectionSpec("Floor", 10, 20, 18000), new SectionSpec("Lower Bowl", 12, 24, 12000),
                        new SectionSpec("Upper Bowl", 10, 30, 6500))));

        publish(asOrganizer, new CreateEventRequest(
                "Symphony Under the Stars",
                "Announced, but sales have not opened yet.",
                "Hillside Amphitheatre",
                now.plus(Duration.ofDays(60)),
                now.plus(Duration.ofDays(2)),
                false,
                6,
                List.of(new SectionSpec("Orchestra", 8, 16, 9500), new SectionSpec("Lawn", 5, 20, 3500))));

        log.info("Seeded demo data: {} / {} and {} / {}", ORGANIZER_EMAIL, ORGANIZER_PASSWORD, BUYER_EMAIL,
                BUYER_PASSWORD);
    }

    private void publish(AuthenticatedUser organizer, CreateEventRequest request) {
        eventService.publish(eventService.create(organizer, request).id(), organizer);
    }
}
