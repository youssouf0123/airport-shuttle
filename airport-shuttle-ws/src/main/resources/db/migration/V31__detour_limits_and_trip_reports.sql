ALTER TABLE shared_ride_groups ADD COLUMN max_detour_minutes INT NOT NULL DEFAULT 15;
CREATE TABLE trip_reports (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 trip_id BIGINT NOT NULL, reporter_id BIGINT NOT NULL, request_key CHAR(36) NOT NULL,
 category VARCHAR(24) NOT NULL, description VARCHAR(1000) NOT NULL,
 assignee_id BIGINT NULL, resolved_at TIMESTAMP NULL, resolution VARCHAR(500) NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, version INT NOT NULL DEFAULT 0,
 UNIQUE(reporter_id,request_key), INDEX ix_report_queue(resolved_at,id), INDEX ix_report_trip(trip_id,id),
 FOREIGN KEY(trip_id) REFERENCES trips(id), FOREIGN KEY(reporter_id) REFERENCES users(id),
 FOREIGN KEY(assignee_id) REFERENCES users(id)
);
