UPDATE trips SET shared_group_id=NULL WHERE status='REQUESTED' AND driver_id IS NULL;
DELETE s FROM shared_ride_stops s JOIN trips t ON t.id=s.trip_id WHERE NOT (s.group_id <=> t.shared_group_id);
-- Make room immediately before each drop-off for existing intermediate stops.
UPDATE shared_ride_stops SET sequence_no=sequence_no*2 ORDER BY sequence_no DESC;
INSERT INTO shared_ride_stops(group_id,sequence_no,trip_id,stop_type,location_id)
SELECT s.group_id,s.sequence_no-1,s.trip_id,'VIA',t.via_id FROM shared_ride_stops s JOIN trips t ON t.id=s.trip_id WHERE s.stop_type='DROPOFF' AND t.via_id IS NOT NULL;

CREATE TABLE sms_outbox (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, trip_id BIGINT NOT NULL, phone VARCHAR(40) NOT NULL,
 message VARCHAR(500) NOT NULL, status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
 attempts INT NOT NULL DEFAULT 0, available_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 provider_ref VARCHAR(100), INDEX ix_sms_delivery(status,available_at), INDEX ix_sms_trip(trip_id,status),
 FOREIGN KEY(trip_id) REFERENCES trips(id) ON DELETE CASCADE
);
CREATE TABLE trip_transactions (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, trip_id BIGINT NOT NULL, recorded_by BIGINT NOT NULL,
 kind VARCHAR(12) NOT NULL, provider VARCHAR(30) NOT NULL, reference VARCHAR(100) NOT NULL,
 amount_xof BIGINT NOT NULL, status VARCHAR(12) NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(provider,reference,kind), INDEX ix_transaction_trip(trip_id),
 FOREIGN KEY(trip_id) REFERENCES trips(id), FOREIGN KEY(recorded_by) REFERENCES users(id)
);
