ALTER TABLE users ADD COLUMN email_verified BOOLEAN NOT NULL DEFAULT TRUE;
CREATE TABLE auth_action_tokens (
 token_hash CHAR(64) PRIMARY KEY,
 user_id BIGINT NOT NULL,
 purpose VARCHAR(24) NOT NULL,
 expires_at TIMESTAMP NOT NULL,
 consumed_at TIMESTAMP NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY (user_id) REFERENCES users(id),
 INDEX ix_auth_token_user(user_id,purpose,expires_at)
);
