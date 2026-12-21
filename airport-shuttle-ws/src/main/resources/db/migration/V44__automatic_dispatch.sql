INSERT INTO app_settings(setting_key,setting_value) VALUES ('auto_dispatch','0');
-- An automated event has no human actor.
ALTER TABLE trip_events MODIFY actor_id BIGINT NULL,
    ADD INDEX ix_dispatch_release (trip_id,status,actor_id);
CREATE INDEX ix_dispatch_pending ON trips(status,driver_id,id);
CREATE INDEX ix_dispatch_notices ON notifications(user_id,read_at,id);
