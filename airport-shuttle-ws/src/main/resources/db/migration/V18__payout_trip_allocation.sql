CREATE TABLE driver_payout_items (
 payout_id BIGINT NOT NULL,
 trip_id BIGINT NOT NULL UNIQUE,
 gross_units BIGINT NOT NULL,
 earned_units BIGINT NOT NULL,
 PRIMARY KEY(payout_id,trip_id),
 FOREIGN KEY (payout_id) REFERENCES driver_payouts(id),
 FOREIGN KEY (trip_id) REFERENCES trips(id)
);
