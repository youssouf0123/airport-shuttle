ALTER TABLE users ADD location_enabled BOOLEAN NOT NULL DEFAULT FALSE;
-- Drivers must explicitly consent before the first automatic GPS update.
UPDATE users SET duty='OFFLINE',map_lat=NULL,map_lng=NULL,map_at=NULL
 WHERE role='DRIVER' AND duty='ONLINE';
