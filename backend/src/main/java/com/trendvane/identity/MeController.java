package com.trendvane.identity;

import com.trendvane.shared.ApiException;
import com.trendvane.shared.CurrentUser;
import com.trendvane.shared.RateLimiter;
import com.trendvane.shared.TrendvaneProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/me")
class MeController {

    private final UserRepository users;

    private final AuthService auth;
    private final RateLimiter rateLimiter;
    private final TrendvaneProperties props;
    private final SessionService sessions;

    MeController(UserRepository users, AuthService auth, RateLimiter rateLimiter, TrendvaneProperties props, SessionService sessions) {
        this.sessions = sessions;
        this.users = users;
        this.auth = auth;
        this.rateLimiter = rateLimiter;
        this.props = props;
    }

    record ChangePassword(@NotBlank @Size(max = 128) String currentPassword,
                          @NotBlank @Size(min = 10, max = 128) String newPassword) {
    }

    /**
     * Under /me, not /auth: it needs the bearer token, which the frontend leaves off /auth/* calls. Answers with a new
     * session (the refresh cookie's path is /api/v1/auth, which a response from here may set).
     */
    @PostMapping("/password")
    ResponseEntity<AuthController.TokenResponse> changePassword(@Valid @RequestBody ChangePassword req, HttpServletRequest http) {
        UUID userId = CurrentUser.id();
        rateLimiter.check("password-change:" + userId, 5, Duration.ofMinutes(15)); // slows guessing with a stolen access token
        return AuthController.sessionResponse(auth.changePassword(userId, req.currentPassword(), req.newPassword(), AuthController.client(http)),
            props.jwt().refreshTtl());
    }

    @GetMapping("/sessions")
    List<SessionService.SessionDto> sessions() {
        return sessions.list(CurrentUser.id(), CurrentUser.sessionId());
    }

    /** Signs one session out at once: its refresh token stops working and its access tokens are refused. */
    @PostMapping("/sessions/{id}/sign-out")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signOut(@PathVariable UUID id) {
        sessions.signOut(CurrentUser.id(), id);
    }

    @PostMapping("/sessions/sign-out-others")
    Map<String, Integer> signOutOthers() {
        return Map.of("signedOut", sessions.signOutOthers(CurrentUser.id(), CurrentUser.sessionId()));
    }

    record Me(UUID id, String email, String displayName, String timezone, String role) {
        static Me of(User u) {
            return new Me(u.getId(), u.getEmail(), u.getDisplayName(), u.getTimezone(), u.getRole().name());
        }
    }

    record UpdateMe(@Size(min = 1, max = 60) String displayName, @Size(max = 64) String timezone) {
    }

    @GetMapping
    Me me() {
        return Me.of(users.findById(CurrentUser.id()).orElseThrow(() -> ApiException.notFound("User")));
    }

    @PatchMapping
    @Transactional
    Me update(@Valid @RequestBody UpdateMe req) {
        if (req.timezone() != null) {
            try {
                ZoneId.of(req.timezone());
            } catch (DateTimeException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Unknown timezone");
            }
        }
        User user = users.findById(CurrentUser.id()).orElseThrow(() -> ApiException.notFound("User"));
        user.updateProfile(req.displayName() == null ? null : req.displayName().trim(), req.timezone());
        return Me.of(user);
    }
}
