ALTER TABLE users ADD auto_share BOOLEAN NOT NULL DEFAULT FALSE;
CREATE TABLE safety_contacts (
 user_id BIGINT NOT NULL, phone VARCHAR(16) NOT NULL, name VARCHAR(80) NOT NULL,
 relationship VARCHAR(60) NOT NULL, whatsapp BOOLEAN NOT NULL DEFAULT FALSE,
 PRIMARY KEY(user_id,phone), FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
);
CREATE TABLE ride_links (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, token_hash BINARY(32) NOT NULL UNIQUE,
 trip_id BIGINT NOT NULL, owner_id BIGINT NOT NULL, driver_id BIGINT NOT NULL,
 purpose VARCHAR(12) NOT NULL, expires_at TIMESTAMP NOT NULL, revoked_at TIMESTAMP NULL,
 INDEX ix_trip_link(trip_id,owner_id,revoked_at), INDEX ix_owner_link(owner_id,revoked_at),
 FOREIGN KEY(trip_id) REFERENCES trips(id) ON DELETE CASCADE,
 FOREIGN KEY(owner_id) REFERENCES users(id)
);
CREATE TABLE safety_incidents (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, trip_id BIGINT NOT NULL, reporter_id BIGINT NOT NULL,
 request_id CHAR(36) NOT NULL, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 lat DOUBLE, lng DOUBLE, located_at TIMESTAMP NULL, vehicle VARCHAR(255),
 acknowledged_by BIGINT, acknowledged_at TIMESTAMP NULL, resolved_by BIGINT, resolved_at TIMESTAMP NULL,
 UNIQUE KEY uq_sos(reporter_id,request_id), INDEX ix_open_sos(resolved_at,id),
 INDEX ix_sos_trip(trip_id,reporter_id,resolved_at),
 FOREIGN KEY(trip_id) REFERENCES trips(id) ON DELETE CASCADE,
 FOREIGN KEY(reporter_id) REFERENCES users(id)
);
ALTER TABLE sms_outbox MODIFY message VARCHAR(1000) NOT NULL,
 ADD safety_link BIGINT NULL, ADD incident_id BIGINT NULL,
 ADD channel VARCHAR(12) NOT NULL DEFAULT 'SMS',
 ADD INDEX ix_message_safety(safety_link), ADD INDEX ix_message_sos(incident_id);
