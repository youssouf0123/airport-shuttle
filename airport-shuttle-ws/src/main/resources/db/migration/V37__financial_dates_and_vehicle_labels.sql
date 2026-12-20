ALTER TABLE vehicles ADD COLUMN display_label VARCHAR(200)
 GENERATED ALWAYS AS (CONCAT(vehicle_year,' ',make,' ',model,' · ',color)) STORED;
ALTER TABLE users MODIFY vehicle VARCHAR(200) NULL, ADD UNIQUE KEY uq_vehicle_assignment(vehicle_id);
UPDATE users u JOIN vehicles v ON v.id=u.vehicle_id SET u.vehicle=v.display_label;

ALTER TABLE trips ADD COLUMN completed_at TIMESTAMP NULL,
 ADD COLUMN vehicle_snapshot VARCHAR(200) NULL,
 ADD INDEX ix_trip_completed(status,completed_at,driver_id);
-- Older trips only have the last known vehicle label. Freeze it now.
UPDATE trips t LEFT JOIN users u ON u.id=t.driver_id
 LEFT JOIN (SELECT trip_id,MIN(created_at) AS finished FROM trip_events
            WHERE status='COMPLETED' GROUP BY trip_id) e ON e.trip_id=t.id
 SET t.completed_at=IF(t.status='COMPLETED',COALESCE(e.finished,t.updated_at),NULL),
     t.vehicle_snapshot=u.vehicle
 WHERE t.status IN ('COMPLETED','CANCELLED');

ALTER TABLE trip_transactions ADD COLUMN confirmed_at TIMESTAMP NULL,
 ADD INDEX ix_transaction_confirmed(status,confirmed_at);
-- Historical confirmations did not store the reconciliation time.
UPDATE trip_transactions SET confirmed_at=created_at WHERE status='CONFIRMED';

ALTER TABLE driver_payouts ADD COLUMN driver_amount_xof BIGINT NULL,
 ADD INDEX ix_driver_paid(driver_id,paid_at);
UPDATE driver_payouts SET driver_amount_xof=amount_units WHERE driver_id IS NOT NULL AND currency='XOF';
-- Preserve the former finance conversion where complete allocations exist.
UPDATE driver_payouts p JOIN (
 SELECT i.payout_id,SUM(i.earned_units) allocated,ROUND(SUM(i.earned_units*t.usd_xof_rate)/100) converted
 FROM driver_payout_items i JOIN trips t ON t.id=i.trip_id GROUP BY i.payout_id
) a ON a.payout_id=p.id SET p.driver_amount_xof=a.converted
 WHERE p.driver_id IS NOT NULL AND p.currency='USD' AND p.amount_units=a.allocated;
