CREATE TABLE company_expenses (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 recorded_by BIGINT NOT NULL,
 request_id CHAR(36) NOT NULL,
 spent_on DATE NOT NULL,
 category VARCHAR(24) NOT NULL,
 vehicle_id BIGINT NULL,
 amount_xof BIGINT NOT NULL,
 description VARCHAR(300) NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE KEY uq_expense_request(recorded_by, request_id),
 FOREIGN KEY (vehicle_id) REFERENCES vehicles(id),
 FOREIGN KEY (recorded_by) REFERENCES users(id),
 INDEX ix_expense_date(spent_on,id),
 INDEX ix_vehicle_expense(vehicle_id,spent_on,id)
);
CREATE INDEX ix_company_completion ON trip_events(status,created_at,trip_id);
CREATE INDEX ix_company_paid ON driver_payouts(paid_at);
CREATE INDEX ix_company_collections ON trip_transactions(status,created_at);
