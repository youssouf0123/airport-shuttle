ALTER TABLE trips
  ADD INDEX ix_driver_completed(driver_id,status,completed_at,id),
  ADD INDEX ix_shared_queue(status,ride_type,driver_id,pickup_at,id);
CREATE TABLE payout_requests (
  recorded_by BIGINT NOT NULL,
  request_id CHAR(36) NOT NULL,
  details VARBINARY(512) NOT NULL,
  payout_id BIGINT NULL,
  PRIMARY KEY(recorded_by,request_id),
  UNIQUE KEY uq_request_payout(payout_id),
  FOREIGN KEY (recorded_by) REFERENCES users(id),
  FOREIGN KEY (payout_id) REFERENCES driver_payouts(id)
);
