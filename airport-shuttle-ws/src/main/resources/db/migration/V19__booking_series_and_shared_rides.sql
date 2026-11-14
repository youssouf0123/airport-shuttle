CREATE TABLE trip_series (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 passenger_id BIGINT NOT NULL,
 kind VARCHAR(20) NOT NULL,
 frequency VARCHAR(20) NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY (passenger_id) REFERENCES users(id)
);
ALTER TABLE trips ADD COLUMN series_id BIGINT NULL;
ALTER TABLE trips ADD CONSTRAINT fk_trip_series FOREIGN KEY (series_id) REFERENCES trip_series(id);
CREATE INDEX ix_trip_series_pickup ON trips(series_id,pickup_at);

CREATE TABLE shared_ride_groups (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 dispatcher_id BIGINT NOT NULL,
 driver_id BIGINT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY (dispatcher_id) REFERENCES users(id),
 FOREIGN KEY (driver_id) REFERENCES users(id)
);
ALTER TABLE trips ADD COLUMN shared_group_id BIGINT NULL;
ALTER TABLE trips ADD CONSTRAINT fk_trip_shared_group FOREIGN KEY (shared_group_id) REFERENCES shared_ride_groups(id);
CREATE INDEX ix_trip_shared_group ON trips(shared_group_id);
