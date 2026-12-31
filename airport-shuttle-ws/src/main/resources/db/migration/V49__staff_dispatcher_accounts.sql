ALTER TABLE staff_members ADD COLUMN dispatcher_user_id BIGINT NULL UNIQUE,
    ADD CONSTRAINT fk_staff_dispatcher_user FOREIGN KEY (dispatcher_user_id) REFERENCES users(id);
