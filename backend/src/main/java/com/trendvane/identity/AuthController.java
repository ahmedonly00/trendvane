package com.trendvane.identity;

import com.trendvane.shared.ApiException;
import com.trendvane.shared.CurrentUser;
import com.trendvane.shared.TrendvaneProperties;
import com.trendvane.shared.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    static final String COOKIE = "tv_refresh";
    private static final String COOKIE_PATH = "/api/v1/auth";

    private final AuthService auth;
    private final RateLimiter rateLimiter;
    private final TrendvaneProperties props;

    AuthController(AuthService auth, RateLimiter rateLimiter, TrendvaneProperties props) {
        this.auth = auth;
        this.rateLimiter = rateLimiter;
        this.props = props;
    }

    record RegisterRequest(@NotBlank @Email @Size(max = 254) String email,
                           @NotBlank @Size(min = 10, max = 128) String password,
                           @NotBlank @Size(max = 60) String displayName) {
    }

    record LoginRequest(@NotBlank @Email String email, @NotBlank @Size(max = 128) String password) {
    }

    record ForgotRequest(@NotBlank @Email String email) {
    }

    record ResetRequest(@NotBlank String token, @NotBlank @Size(min = 10, max = 128) String newPassword) {
    }

    record ChangePasswordRequest(@NotBlank @Size(max = 128) String currentPassword,
                                 @NotBlank @Size(min = 10, max = 128) String newPassword) {
    }

    record TokenResponse(String accessToken, long expiresIn, MeController.Me user) {
    }

    @PostMapping("/register")
    ResponseEntity<Map<String, UUID>> register(@Valid @RequestBody RegisterRequest req, HttpServletRequest http) {
        rateLimiter.check("register:" + http.getRemoteAddr(), 10, Duration.ofMinutes(10));
        User user = auth.register(req.email(), req.password(), req.displayName());
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("userId", user.getId()));
    }

    @PostMapping("/login")
    ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest req, HttpServletRequest http) {
        rateLimiter.check("login-ip:" + http.getRemoteAddr(), 20, Duration.ofMinutes(1));
        rateLimiter.check("login-email:" + req.email().toLowerCase(), 5, Duration.ofMinutes(1));
        return withCookie(auth.login(req.email(), req.password()));
    }

    @PostMapping("/refresh")
    ResponseEntity<TokenResponse> refresh(@CookieValue(name = COOKIE, required = false) String token) {
        if (token == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "Session expired, please sign in again");
        }
        return withCookie(auth.refresh(token));
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@CookieValue(name = COOKIE, required = false) String token) {
        if (token != null) auth.logout(token);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString()).build();
    }

    @PostMapping("/password/forgot")
    ResponseEntity<Void> forgot(@Valid @RequestBody ForgotRequest req, HttpServletRequest http) {
        rateLimiter.check("forgot:" + http.getRemoteAddr(), 5, Duration.ofMinutes(10));
        auth.forgotPassword(req.email());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/password/reset")
    ResponseEntity<Void> reset(@Valid @RequestBody ResetRequest req) {
        auth.resetPassword(req.token(), req.newPassword());
        return ResponseEntity.noContent().build();
    }

    /** Needs a signed-in user (CurrentUser answers 401 otherwise, although /auth/** is open to anonymous requests). */
    @PostMapping("/password/change")
    ResponseEntity<TokenResponse> changePassword(@Valid @RequestBody ChangePasswordRequest req) {
        UUID userId = CurrentUser.id();
        rateLimiter.check("password-change:" + userId, 5, Duration.ofMinutes(15)); // slows guessing with a stolen access token
        return withCookie(auth.changePassword(userId, req.currentPassword(), req.newPassword()));
    }

    private ResponseEntity<TokenResponse> withCookie(AuthService.Session s) {
        return ResponseEntity.ok()
            .header(HttpHeaders.SET_COOKIE, cookie(s.refreshToken(), props.jwt().refreshTtl()).toString())
            .body(new TokenResponse(s.accessToken(), s.expiresIn(), MeController.Me.of(s.user())));
    }

    private static ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(true).sameSite("Strict")
            .path(COOKIE_PATH).maxAge(maxAge).build();
    }
}
