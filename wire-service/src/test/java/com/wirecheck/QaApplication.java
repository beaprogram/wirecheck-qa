package com.wirecheck;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

public class QaApplication {
    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(WireCheckApplication.class, Support.class);
        app.addListeners((ApplicationListener<ApplicationReadyEvent>) event -> {
            if (event.getApplicationContext().getEnvironment().matchesProfiles("qa")) {
                var context = (ServletWebServerApplicationContext) event.getApplicationContext();
                System.out.println("WIRECHECK_QA_PORT=" + context.getWebServer().getPort());
            }
        });
        app.run(args);
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Profile("qa")
    static class Support {
        @Bean @Primary
        FixtureClock fixtureClock() { return new FixtureClock(); }

        @Bean @Order(0)
        SecurityFilterChain fixtureChain(HttpSecurity http) throws Exception {
            return http.securityMatcher("/qa-fixtures/**")
                    .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                    .requestCache(cache -> cache.disable()).csrf(csrf -> csrf.disable())
                    .authorizeHttpRequests(auth -> auth.anyRequest().permitAll()).build();
        }

        @Bean
        ApplicationRunner seedDualActor(JdbcTemplate jdbc, PasswordEncoder encoder,
                                        @Value("${WIRECHECK_DUAL_PASSWORD}") String password) {
            return args -> jdbc.update("""
                    INSERT INTO demo_users (username, password_hash, role) VALUES ('qa-dual', ?, 'MAKER')
                    ON CONFLICT (username) DO UPDATE SET password_hash = excluded.password_hash
                    """, encoder.encode(password));
        }

        @Bean
        DaoAuthenticationProvider fixtureAuthentication(UserDetailsService users, PasswordEncoder encoder) {
            var provider = new DaoAuthenticationProvider(username -> {
                var user = users.loadUserByUsername(username);
                return "qa-dual".equals(username)
                        ? User.withUserDetails(user).roles("MAKER", "CHECKER").build()
                        : user;
            });
            provider.setPasswordEncoder(encoder);
            return provider;
        }
    }

    @RestController
    @Profile("qa")
    static class FixtureApi {
        private final JdbcTemplate jdbc;
        private final FixtureClock clock;
        private final SettlementJob settlements;
        private final byte[] key;

        FixtureApi(JdbcTemplate jdbc, FixtureClock clock, SettlementJob settlements, @Value("${WIRECHECK_QA_KEY}") String key) {
            if (key.length() < 32) {
                throw new IllegalArgumentException("Provide a disposable QA fixture key of at least 32 characters.");
            }
            this.jdbc = jdbc;
            this.clock = clock;
            this.settlements = settlements;
            this.key = key.getBytes(StandardCharsets.UTF_8);
        }

        @PostMapping("/qa-fixtures/accounts")
        @ResponseStatus(HttpStatus.CREATED)
        public AccountFixture account(@RequestHeader("X-WireCheck-QA-Key") String token,
                                      @RequestBody AccountSetup setup) {
            authenticate(token);
            if (setup.currency() == null || !setup.currency().matches("CAD|USD")
                    || setup.status() == null || !setup.status().matches("ACTIVE|FROZEN")
                    || setup.balance() == null || setup.balance().signum() < 0
                    || setup.balance().scale() > 2 || setup.balance().compareTo(new BigDecimal("9000000")) > 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid synthetic account fixture.");
            }
            UUID id = UUID.randomUUID();
            String account = id.toString().replace("-", "");
            jdbc.update("""
                    INSERT INTO accounts (id,institution,transit,account_number,holder_name,currency,available_balance,status)
                    VALUES (?, '000', '00009', ?, 'MHB HTTP Fixture', ?, ?, ?)
                    """, id, account, setup.currency(), setup.balance(), setup.status());
            return new AccountFixture(id);
        }

        @PutMapping("/qa-fixtures/clock")
        @ResponseStatus(HttpStatus.NO_CONTENT)
        public void freeze(@RequestHeader("X-WireCheck-QA-Key") String token, @RequestBody ClockSetup setup) {
            authenticate(token);
            if (setup.instant() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "An instant is required.");
            }
            clock.instant.set(setup.instant());
        }

        @DeleteMapping("/qa-fixtures/clock")
        @ResponseStatus(HttpStatus.NO_CONTENT)
        public void reset(@RequestHeader("X-WireCheck-QA-Key") String token) {
            authenticate(token);
            clock.instant.set(null);
        }

        @PostMapping("/qa-fixtures/watchlist")
        @ResponseStatus(HttpStatus.NO_CONTENT)
        public void watch(@RequestHeader("X-WireCheck-QA-Key") String token, @RequestBody WatchlistSetup setup) {
            authenticate(token);
            if (setup.name() == null || setup.name().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A synthetic name is required.");
            }
            jdbc.update("INSERT INTO sanctions_watchlist (normalized_name) VALUES (?) ON CONFLICT DO NOTHING",
                    setup.name().strip().toLowerCase(Locale.ROOT));
        }

        @PostMapping(value = "/qa-fixtures/settlement-files/{date}", produces = MediaType.TEXT_PLAIN_VALUE)
        public byte[] settlementFile(@RequestHeader("X-WireCheck-QA-Key") String token,
                                     @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) throws IOException {
            authenticate(token);
            try {
                return Files.readAllBytes(settlements.write(date));
            } catch (IllegalArgumentException exception) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, exception.getMessage());
            }
        }

        private void authenticate(String token) {
            if (!MessageDigest.isEqual(key, token.getBytes(StandardCharsets.UTF_8))) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Fixture key rejected.");
            }
        }
    }

    static class FixtureClock extends Clock {
        private final AtomicReference<Instant> instant = new AtomicReference<>();
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        @Override public Instant instant() {
            Instant current = instant.get();
            return current == null ? Instant.now() : current;
        }
    }

    record AccountSetup(String currency, String status, BigDecimal balance) {}
    record AccountFixture(UUID id) {}
    record ClockSetup(Instant instant) {}
    record WatchlistSetup(String name) {}
}
