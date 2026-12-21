CREATE TABLE mobile_devices (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 user_id BIGINT NOT NULL, session_hash CHAR(64) NOT NULL, session_pk CHAR(36) NOT NULL,
 INDEX(session_pk),
 token VARCHAR(2048) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 language CHAR(2) NOT NULL,
 registered_at TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP(3),
 UNIQUE KEY uq_mobile_token(token), INDEX ix_mobile_user(user_id,session_hash),
 FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
);
CREATE TABLE mobile_deliveries (
 device_id BIGINT NOT NULL, event_key VARCHAR(80) NOT NULL,
 attempts INT NOT NULL DEFAULT 0, sent BOOLEAN NOT NULL DEFAULT FALSE,
 retry_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(device_id,event_key),
 FOREIGN KEY(device_id) REFERENCES mobile_devices(id) ON DELETE CASCADE
);
CREATE TABLE mobile_location_grants (
 driver_id BIGINT PRIMARY KEY, token_hash CHAR(64) NOT NULL UNIQUE,
 session_hash CHAR(64) NOT NULL, session_pk CHAR(36) NOT NULL,
 INDEX(session_pk), last_fix BIGINT NOT NULL DEFAULT 0,
 FOREIGN KEY(driver_id) REFERENCES users(id) ON DELETE CASCADE
);
