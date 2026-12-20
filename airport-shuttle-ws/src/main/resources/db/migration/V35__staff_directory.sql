CREATE TABLE staff_members (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 first_name VARCHAR(50) NOT NULL,
 last_name VARCHAR(50) NOT NULL,
 position_code VARCHAR(20) NOT NULL,
 custom_title VARCHAR(80) NULL,
 phone VARCHAR(30) NULL,
 email VARCHAR(190) NULL,
 active BOOLEAN NOT NULL DEFAULT TRUE,
 updated_by BIGINT NOT NULL,
 updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
 FOREIGN KEY (updated_by) REFERENCES users(id),
 INDEX ix_staff_directory(active,last_name,first_name,id)
);
