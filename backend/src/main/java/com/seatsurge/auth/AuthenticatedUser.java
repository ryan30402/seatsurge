package com.seatsurge.auth;

import java.util.UUID;

import org.springframework.security.oauth2.jwt.Jwt;

/** The caller, as described by their verified access token. No database round trip needed. */
public record AuthenticatedUser(UUID id, String email, Role role) {

    public static AuthenticatedUser from(Jwt jwt) {
        return new AuthenticatedUser(
                UUID.fromString(jwt.getSubject()),
                jwt.getClaimAsString(JwtService.CLAIM_EMAIL),
                Role.valueOf(jwt.getClaimAsString(JwtService.CLAIM_ROLE)));
    }

    public boolean isAdmin() {
        return role == Role.ADMIN;
    }
}
