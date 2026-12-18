package com.trendvane.audit;

import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** Append-only audit trail. Joins the caller's transaction so an audit row exists iff the change committed. */
@Service
public class AuditService {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public AuditService(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void record(UUID actorUserId, String action, String entity, Object entityId, Map<String, ?> data) {
        jdbc.update("INSERT INTO audit_event (actor_user_id, action, entity, entity_id, data) VALUES (?, ?, ?, ?, ?::jsonb)",
            actorUserId, action, entity, entityId == null ? null : entityId.toString(), json.writeValueAsString(data));
    }
}
