package com.trendvane.shared;

import java.time.Duration;
import java.util.Collection;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Makes signing a session out take effect at once: access tokens carry their session id ("sid"), and a signed-out
 * session's id is kept here until every access token it issued has expired, so the JWT check refuses them.
 */
@Component
public class SessionRevocations {

    private final StringRedisTemplate redis;
    private final Duration ttl;

    public SessionRevocations(StringRedisTemplate redis, TrendvaneProperties props) {
        this.redis = redis;
        this.ttl = props.jwt().accessTtl().plusMinutes(2); // the JWT check allows 60 s of clock skew
    }

    /** After the caller's transaction commits (at once without one), so a rollback never signs a session out. */
    public void revoke(Collection<UUID> sessionIds) {
        if (sessionIds.isEmpty()) return;
        Runnable write = () -> sessionIds.forEach(id -> redis.opsForValue().set(key(id.toString()), "1", ttl));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    write.run();
                }
            });
        } else {
            write.run();
        }
    }

    /** The given sessions that are signed out, in one round trip. */
    public java.util.Set<String> revokedAmong(java.util.List<String> sessionIds) {
        if (sessionIds.isEmpty()) return java.util.Set.of();
        java.util.List<String> values = redis.opsForValue().multiGet(sessionIds.stream().map(SessionRevocations::key).toList());
        java.util.Set<String> out = new java.util.HashSet<>();
        for (int i = 0; i < sessionIds.size(); i++) if (values != null && values.get(i) != null) out.add(sessionIds.get(i));
        return out;
    }

    public boolean isRevoked(String sessionId) {
        return Boolean.TRUE.equals(redis.hasKey(key(sessionId)));
    }

    private static String key(String sessionId) {
        return "sid-revoked:" + sessionId;
    }
}
