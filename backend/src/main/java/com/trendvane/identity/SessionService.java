package com.trendvane.identity;

import com.trendvane.audit.AuditService;
import com.trendvane.shared.ApiException;
import com.trendvane.shared.SessionRevocations;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A session is one sign-in: the family of refresh tokens it rotated through. */
@Service
class SessionService {

    record SessionDto(UUID id, String userAgent, String ipAddress, Instant signedInAt, Instant lastActiveAt, boolean current) {
    }

    private final JdbcTemplate jdbc;
    private final SessionRevocations revocations;
    private final AuditService audit;

    SessionService(JdbcTemplate jdbc, SessionRevocations revocations, AuditService audit) {
        this.jdbc = jdbc;
        this.revocations = revocations;
        this.audit = audit;
    }

    /** Signed-in sessions, most recently active first; device and address are from the latest refresh. */
    List<SessionDto> list(UUID userId, UUID currentSession) {
        return jdbc.query("""
            SELECT family_id, min(created_at) AS signed_in_at, max(created_at) AS last_active_at,
              (array_agg(user_agent ORDER BY created_at DESC))[1] AS user_agent,
              (array_agg(ip_address ORDER BY created_at DESC))[1] AS ip_address
            FROM refresh_tokens
            WHERE family_id IN (SELECT family_id FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL AND expires_at > now())
            GROUP BY family_id ORDER BY last_active_at DESC LIMIT 50""",
            (rs, i) -> {
                UUID id = rs.getObject("family_id", UUID.class);
                return new SessionDto(id, rs.getString("user_agent"), rs.getString("ip_address"),
                    rs.getTimestamp("signed_in_at").toInstant(), rs.getTimestamp("last_active_at").toInstant(), id.equals(currentSession));
            }, userId);
    }

    @Transactional
    void signOut(UUID userId, UUID sessionId) {
        int n = jdbc.update("UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = ? AND family_id = ? AND revoked_at IS NULL",
            userId, sessionId);
        if (n == 0) throw ApiException.notFound("Session");
        revocations.revoke(List.of(sessionId));
        audit.record(userId, "SESSION_SIGNED_OUT", "session", sessionId, Map.of());
    }

    /** Every session except the caller's; all of them when the caller's token predates session ids. */
    @Transactional
    int signOutOthers(UUID userId, UUID currentSession) {
        List<UUID> others = jdbc.queryForList("""
            SELECT DISTINCT family_id FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL""", UUID.class, userId)
            .stream().filter(f -> !f.equals(currentSession)).toList();
        if (others.isEmpty()) return 0;
        jdbc.update("UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = ? AND revoked_at IS NULL AND family_id = ANY (?)",
            userId, others.toArray(UUID[]::new));
        revocations.revoke(others);
        audit.record(userId, "SESSIONS_SIGNED_OUT_ELSEWHERE", "user", userId, Map.of("sessions", others.size()));
        return others.size();
    }
}
