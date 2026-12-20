ALTER TABLE users ADD COLUMN dispatch_access ENUM('DISPATCHER','MANAGER','ADMINISTRATOR') NOT NULL DEFAULT 'DISPATCHER';
-- Preserve operational permissions for existing operators without granting access administration.
UPDATE users SET dispatch_access='MANAGER' WHERE role='DISPATCHER';
CREATE TABLE operation_audit (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 occurred_at TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP(3) NOT NULL,
 actor_id BIGINT NOT NULL, actor_role VARCHAR(24) NOT NULL,
 action VARCHAR(150) NOT NULL, target VARCHAR(140) NOT NULL,
 result SMALLINT NOT NULL, INDEX ix_audit_actor(actor_id,id)
);
ALTER TABLE trips ADD COLUMN booking_fingerprint CHAR(64) NULL;
