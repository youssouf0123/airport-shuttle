ALTER TABLE users
 ADD duty ENUM('ONLINE','BREAK','OFFLINE') NOT NULL DEFAULT 'OFFLINE',
 ADD duty_seen TIMESTAMP NULL,
 ADD map_lat DOUBLE NULL, ADD map_lng DOUBLE NULL, ADD map_at TIMESTAMP NULL;
ALTER TABLE driver_documents ADD expires_on DATE NULL;
ALTER TABLE vehicle_documents ADD expires_on DATE NULL;
CREATE TABLE vehicle_service (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 vehicle_id BIGINT NOT NULL, recorded_by BIGINT NOT NULL, request_id CHAR(36) NOT NULL,
 service_type VARCHAR(24) NOT NULL, performed_on DATE NOT NULL,
 odometer INT NOT NULL, next_date DATE NULL, next_km INT NULL,
 cost_xof BIGINT NOT NULL, notes VARCHAR(300) NOT NULL,
 FOREIGN KEY(vehicle_id) REFERENCES vehicles(id),
 FOREIGN KEY(recorded_by) REFERENCES users(id),
 UNIQUE KEY uq_service_request(recorded_by,request_id),
 INDEX ix_service_history(vehicle_id,service_type,performed_on,id)
);
