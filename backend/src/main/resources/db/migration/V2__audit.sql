-- Append-only: the application never updates or deletes audit rows.
CREATE TABLE audit_event (
    id            bigserial PRIMARY KEY,
    actor_user_id uuid,
    action        text NOT NULL,
    entity        text NOT NULL,
    entity_id     text,
    data          jsonb NOT NULL DEFAULT '{}'::jsonb,
    ip            text,
    created_at    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX audit_event_entity_idx ON audit_event (entity, entity_id, created_at);
CREATE INDEX audit_event_actor_idx ON audit_event (actor_user_id, created_at);
