-- Null preserves the manual payment workflow for bookings made before this release.
ALTER TABLE trips ADD COLUMN payment_method VARCHAR(20) NULL;
CREATE TABLE ride_checkouts (
 id CHAR(36) PRIMARY KEY,
 passenger_id BIGINT NOT NULL,
 request_key VARCHAR(80) NOT NULL,
 provider VARCHAR(20) NOT NULL,
 amount_xof BIGINT NOT NULL,
 snapshot JSON NOT NULL,
 provider_token VARCHAR(160) COLLATE utf8mb4_bin,
 redirect_url TEXT,
 state VARCHAR(16) NOT NULL,
 first_trip BIGINT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 checked_at TIMESTAMP NULL,
 UNIQUE KEY uq_checkout_request (passenger_id,request_key),
 UNIQUE KEY uq_checkout_token (provider_token),
 INDEX ix_checkout_check (state,checked_at),
 FOREIGN KEY (passenger_id) REFERENCES users(id),
 FOREIGN KEY (first_trip) REFERENCES trips(id)
) DEFAULT CHARSET=utf8mb4;
