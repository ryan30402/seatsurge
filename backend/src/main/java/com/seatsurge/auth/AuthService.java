package com.seatsurge.auth;

import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import com.seatsurge.common.ApiException;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    public record Session(User user, JwtService.IssuedToken token) {
    }

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final Clock clock;
    /** Hash compared against when the account does not exist, so both paths cost the same. */
    private final String decoyHash;

    public AuthService(UserRepository users, PasswordEncoder passwordEncoder, JwtService jwtService, Clock clock) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.clock = clock;
        this.decoyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    public Session register(String email, String rawPassword, String displayName) {
        String normalizedEmail = normalize(email);
        if (users.findByEmail(normalizedEmail).isPresent()) {
            throw ApiException.conflict("EMAIL_TAKEN", "An account with this email already exists");
        }
        User user = new User(UUID.randomUUID(), normalizedEmail, passwordEncoder.encode(rawPassword),
                displayName.trim(), Role.USER, clock.instant());
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            // Two concurrent sign-ups both passed the check above; the unique index settled it.
            throw ApiException.conflict("EMAIL_TAKEN", "An account with this email already exists");
        }
        return new Session(user, jwtService.issue(user));
    }

    public Session login(String email, String rawPassword) {
        Optional<User> found = users.findByEmail(normalize(email));
        // Always run one hash comparison. Returning early for unknown emails would let an
        // attacker enumerate accounts by measuring response time.
        boolean matches = passwordEncoder.matches(rawPassword, found.map(User::getPasswordHash).orElse(decoyHash));
        if (found.isEmpty() || !matches) {
            throw ApiException.unauthorized("Invalid email or password");
        }
        return new Session(found.get(), jwtService.issue(found.get()));
    }

    public User get(UUID id) {
        return users.findById(id).orElseThrow(() -> ApiException.notFound("User"));
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
