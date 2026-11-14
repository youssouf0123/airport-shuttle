CREATE TABLE trip_ratings (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 trip_id BIGINT NOT NULL UNIQUE,
 passenger_id BIGINT NOT NULL,
 driver_id BIGINT NOT NULL,
 score TINYINT NOT NULL,
 comment VARCHAR(1000) NOT NULL DEFAULT '',
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY (trip_id) REFERENCES trips(id),
 FOREIGN KEY (passenger_id) REFERENCES users(id),
 FOREIGN KEY (driver_id) REFERENCES users(id),
 CONSTRAINT chk_trip_rating_score CHECK (score BETWEEN 1 AND 5)
);
CREATE TABLE driver_payouts (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 driver_id BIGINT NOT NULL,
 period_from DATE NOT NULL,
 period_to DATE NOT NULL,
 amount_units BIGINT NOT NULL,
 currency CHAR(3) NOT NULL DEFAULT 'USD',
 method VARCHAR(50) NOT NULL,
 reference VARCHAR(120) NOT NULL DEFAULT '',
 paid_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 recorded_by BIGINT NOT NULL,
 UNIQUE KEY uq_driver_payout_period(driver_id,period_from,period_to),
 FOREIGN KEY (driver_id) REFERENCES users(id),
 FOREIGN KEY (recorded_by) REFERENCES users(id)
);
CREATE INDEX ix_trip_rating_driver ON trip_ratings(driver_id,created_at);
