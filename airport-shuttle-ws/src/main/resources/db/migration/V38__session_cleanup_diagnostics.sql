CREATE TABLE session_cleanup_conflicts (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 occurred_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 connection_id BIGINT NOT NULL,
 mysql_code INT NOT NULL,
 sql_state CHAR(5),
 attempt INT NOT NULL,
 batch_size INT NOT NULL,
 INDEX ix_cleanup_time(occurred_at)
);
