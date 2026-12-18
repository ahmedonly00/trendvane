package com.trendvane.shared;

import java.util.UUID;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Resolves the authenticated user's id from the JWT subject. */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static UUID id() {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken t) {
            return UUID.fromString(t.getToken().getSubject());
        }
        throw new ApiException(org.springframework.http.HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED",
            "Authentication required");
    }
}
