CREATE TABLE shared_ride_stops (
 group_id BIGINT NOT NULL,
 sequence_no INT NOT NULL,
 trip_id BIGINT NOT NULL,
 stop_type VARCHAR(10) NOT NULL,
 location_id BIGINT NOT NULL,
 PRIMARY KEY(group_id,sequence_no),
 UNIQUE KEY uq_shared_trip_stop(group_id,trip_id,stop_type),
 FOREIGN KEY (group_id) REFERENCES shared_ride_groups(id) ON DELETE CASCADE,
 FOREIGN KEY (trip_id) REFERENCES trips(id),
 FOREIGN KEY (location_id) REFERENCES locations(id)
);
