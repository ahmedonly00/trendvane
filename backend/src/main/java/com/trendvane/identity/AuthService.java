package com.trendvane.identity;

import com.trendvane.audit.AuditService;
import com.trendvane.shared.ApiException;
import com.trendvane.shared.SessionRevocations;
import com.trendvane.shared.TrendvaneProperties;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordResetTokenRepository resetTokens;
    private final PasswordEncoder encoder;
    private final JwtEncoder jwtEncoder;
    private final TrendvaneProperties props;
    private final AuditService audit;
    private final JavaMailSender mail;
    private final SessionRevocations revocations;
    /** Equalises login timing when the email does not exist. */
    private final String dummyHash;

    AuthService(UserRepository users, RefreshTokenRepository refreshTokens, PasswordResetTokenRepository resetTokens,
                PasswordEncoder encoder, JwtEncoder jwtEncoder, TrendvaneProperties props, AuditService audit,
                JavaMailSender mail, SessionRevocations revocations) {
        this.revocations = revocations;
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.resetTokens = resetTokens;
        this.encoder = encoder;
        this.jwtEncoder = jwtEncoder;
        this.props = props;
        this.audit = audit;
        this.mail = mail;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    /** Access token plus the raw refresh token (to be put in an httpOnly cookie). */
    public record Session(String accessToken, long expiresIn, String refreshToken, User user, UUID refreshTokenId) {
    }

    /** Where a sign-in or refresh came from, shown in the session list. */
    public record Client(String userAgent, String ipAddress) {
        public Client {
            userAgent = userAgent == null ? null : userAgent.substring(0, Math.min(userAgent.length(), 300));
            ipAddress = ipAddress == null ? null : ipAddress.substring(0, Math.min(ipAddress.length(), 64));
        }
    }

    @Transactional
    public User register(String email, String password, String displayName) {
        String normalized = email.trim().toLowerCase();
        if (users.existsByEmail(normalized)) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_TAKEN", "An account with this email already exists");
        }
        User.Role role = props.adminEmails().contains(normalized) ? User.Role.ADMIN : User.Role.USER;
        User user = users.save(new User(normalized, encoder.encode(password), displayName.trim(), role));
        audit.record(user.getId(), "USER_REGISTERED", "user", user.getId(), Map.of("role", role.name()));
        return user;
    }

    @Transactional
    public Session login(String email, String password, Client client) {
        User user = users.findByEmail(email.trim().toLowerCase()).orElse(null);
        boolean ok = encoder.matches(password, user == null ? dummyHash : user.getPasswordHash());
        if (user == null || !ok || !user.isActive()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password");
        }
        audit.record(user.getId(), "USER_LOGIN", "user", user.getId(), Map.of());
        return issue(user, UUID.randomUUID(), client);
    }

    /** Rotates the refresh token. Presenting an already-rotated token revokes the whole family (theft signal). */
    @Transactional(noRollbackFor = ApiException.class)
    public Session refresh(String rawRefreshToken, Client client) {
        RefreshToken current = refreshTokens.findByTokenHash(Tokens.hash(rawRefreshToken)).orElseThrow(Unauth::invalid);
        if (current.isRevoked()) {
            refreshTokens.revokeFamily(current.getFamilyId());
            revocations.revoke(List.of(current.getFamilyId()));
            audit.record(current.getUserId(), "REFRESH_TOKEN_REUSE", "user", current.getUserId(),
                Map.of("family", current.getFamilyId()));
            throw Unauth.invalid();
        }
        if (current.isExpired(Instant.now())) {
            throw Unauth.invalid();
        }
        User user = users.findById(current.getUserId()).filter(User::isActive).orElseThrow(Unauth::invalid);
        Session next = issue(user, current.getFamilyId(), client);
        current.revoke(next.refreshTokenId());
        return next;
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        refreshTokens.findByTokenHash(Tokens.hash(rawRefreshToken))
            .ifPresent(t -> {
                refreshTokens.revokeFamily(t.getFamilyId());
                revocations.revoke(List.of(t.getFamilyId()));
            });
    }

    /** Always succeeds from the caller's view, so account existence is not revealed. */
    @Transactional
    public void forgotPassword(String email) {
        users.findByEmail(email.trim().toLowerCase()).filter(User::isActive).ifPresent(user -> {
            String raw = Tokens.newToken();
            resetTokens.save(new PasswordResetToken(user.getId(), Tokens.hash(raw), Instant.now().plus(30, ChronoUnit.MINUTES)));
            SimpleMailMessage msg = new SimpleMailMessage();
            msg.setFrom(props.mailFrom());
            msg.setTo(user.getEmail());
            msg.setSubject("Reset your password");
            msg.setText("Use this link within 30 minutes to reset your password:\n\n"
                + props.baseUrl() + "/reset-password?token=" + raw + "\n\nIf you did not request this, ignore this email.");
            try {
                mail.send(msg);
            } catch (RuntimeException e) {
                log.warn("Password reset email could not be sent: {}", e.getMessage());
            }
            audit.record(user.getId(), "PASSWORD_RESET_REQUESTED", "user", user.getId(), Map.of());
        });
    }

    @Transactional
    public void resetPassword(String rawToken, String newPassword) {
        PasswordResetToken token = resetTokens.findByTokenHash(Tokens.hash(rawToken))
            .filter(t -> t.isUsable(Instant.now()))
            .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TOKEN", "Reset link is invalid or expired"));
        User user = users.findById(token.getUserId()).orElseThrow();
        user.changePassword(encoder.encode(newPassword));
        token.markUsed();
        signOutEverywhere(user.getId());
        audit.record(user.getId(), "PASSWORD_RESET", "user", user.getId(), Map.of());
    }

    /** Checks the current password, signs out every session, then opens a new one so this device stays signed in. */
    @Transactional
    public Session changePassword(UUID userId, String currentPassword, String newPassword, Client client) {
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User"));
        if (!encoder.matches(currentPassword, user.getPasswordHash())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURRENT_PASSWORD", "Your current password is not correct");
        }
        if (encoder.matches(newPassword, user.getPasswordHash())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PASSWORD_UNCHANGED", "Choose a new password that differs from the current one");
        }
        user.changePassword(encoder.encode(newPassword));
        signOutEverywhere(userId);
        audit.record(userId, "PASSWORD_CHANGED", "user", userId, Map.of());
        return issue(user, UUID.randomUUID(), client);
    }

    private void signOutEverywhere(UUID userId) {
        revocations.revoke(refreshTokens.activeFamilies(userId));
        refreshTokens.revokeAllForUser(userId);
    }

    private Session issue(User user, UUID familyId, Client client) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
            .issuer("trendvane")
            .subject(user.getId().toString())
            .issuedAt(now)
            .expiresAt(now.plus(props.jwt().accessTtl()))
            .claim("roles", List.of(user.getRole().name()))
            .claim("sid", familyId.toString()) // the session: signing it out refuses this token at once
            .build();
        String access = jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
            .getTokenValue();
        String raw = Tokens.newToken();
        RefreshToken saved = refreshTokens.save(
            new RefreshToken(user.getId(), Tokens.hash(raw), familyId, now.plus(props.jwt().refreshTtl()), client.userAgent(), client.ipAddress()));
        return new Session(access, props.jwt().accessTtl().toSeconds(), raw, user, saved.getId());
    }

    private static final class Unauth {
        static ApiException invalid() {
            return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "Session expired, please sign in again");
        }
    }
}
