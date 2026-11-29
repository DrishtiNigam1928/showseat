package com.showseat.config;

import com.showseat.event.CreateEventRequest;
import com.showseat.event.EventService;
import com.showseat.user.AppUser;
import com.showseat.user.Role;
import com.showseat.user.UserRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Dev convenience: on an empty database, creates demo accounts and three events so the UI is not blank. */
@Component
@ConditionalOnProperty(prefix = "app.seed", name = "enabled", havingValue = "true")
public class DataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final UserRepository users;
    private final EventService events;
    private final PasswordEncoder encoder;
    private final Clock clock;

    public DataSeeder(UserRepository users, EventService events, PasswordEncoder encoder, Clock clock) {
        this.users = users;
        this.events = events;
        this.encoder = encoder;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (users.count() > 0) {
            return;
        }
        Instant now = clock.instant();
        users.save(new AppUser("Admin", "admin@showseat.dev", encoder.encode("Admin@123"), Role.ADMIN, now));
        users.save(new AppUser("Demo User", "demo@showseat.dev", encoder.encode("Demo@1234"), Role.USER, now));

        events.create(new CreateEventRequest("Neon Nights Live",
                "An open-air electronic night with a full light show.", "Skyline Arena, Bengaluru",
                now.plus(Duration.ofDays(12)), 8, 12, new BigDecimal("1499.00"), 2, new BigDecimal("2999.00")));
        events.create(new CreateEventRequest("Indie Rock Fest",
                "Five up-and-coming bands, one stage, zero filler.", "Riverside Grounds, Pune",
                now.plus(Duration.ofDays(26)), 10, 14, new BigDecimal("899.00"), 3, new BigDecimal("1799.00")));
        events.create(new CreateEventRequest("Stand-Up Saturday",
                "A small room, a big night of comedy.", "The Loft, Mumbai",
                now.plus(Duration.ofDays(40)), 6, 10, new BigDecimal("599.00"), 0, null));

        log.info("Seeded demo data. Admin: admin@showseat.dev / Admin@123, User: demo@showseat.dev / Demo@1234");
    }
}
