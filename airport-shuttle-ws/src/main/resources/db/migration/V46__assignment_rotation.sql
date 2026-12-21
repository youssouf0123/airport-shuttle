ALTER TABLE trips
 ADD offer_until TIMESTAMP(3) NULL,
 ADD offer_failures INT NOT NULL DEFAULT 0,
 ADD offer_expired BOOLEAN NOT NULL DEFAULT FALSE,
 ADD INDEX ix_offer_deadline(status,offer_until,id);
UPDATE trips SET offer_until=NOW(3)+INTERVAL 60 SECOND WHERE status='ASSIGNED';

-- Only timed-out drivers in the current round. Explicit declines live in trip_events.
CREATE TABLE offer_rotation (
 trip_id BIGINT NOT NULL,
 driver_id BIGINT NOT NULL,
 PRIMARY KEY (trip_id,driver_id),
 FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE,
 FOREIGN KEY (driver_id) REFERENCES users(id)
);
