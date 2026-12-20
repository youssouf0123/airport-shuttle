CREATE TABLE vehicle_documents (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 vehicle_id BIGINT NOT NULL,
 uploaded_by BIGINT NOT NULL,
 request_id CHAR(36) NOT NULL,
 description VARCHAR(300) NOT NULL,
 file_name VARCHAR(180) NOT NULL,
 content_type VARCHAR(32) NOT NULL,
 content MEDIUMBLOB NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE KEY uq_vehicle_upload(vehicle_id,uploaded_by,request_id),
 INDEX ix_vehicle_documents(vehicle_id,id),
 FOREIGN KEY (vehicle_id) REFERENCES vehicles(id),
 FOREIGN KEY (uploaded_by) REFERENCES users(id)
);
