CREATE TABLE passenger_payment_preferences (
    user_id BIGINT PRIMARY KEY,
    provider VARCHAR(20) NOT NULL,
    phone VARCHAR(30) NOT NULL DEFAULT '',
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_payment_preference_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);
