ALTER TABLE trips ADD COLUMN fare_discount_percent INT NOT NULL DEFAULT 0;
UPDATE trips SET fare_discount_percent=5 WHERE ride_type='SHARED';
