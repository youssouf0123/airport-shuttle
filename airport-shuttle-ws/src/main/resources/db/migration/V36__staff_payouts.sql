-- Keep one reference sequence and payout history. Existing rows remain driver payouts.
ALTER TABLE driver_payouts
    MODIFY COLUMN driver_id BIGINT NULL,
    ADD COLUMN staff_id BIGINT NULL,
    ADD COLUMN staff_amount_xof BIGINT NULL,
    ADD CONSTRAINT fk_payout_staff FOREIGN KEY (staff_id) REFERENCES staff_members(id),
    ADD UNIQUE KEY uq_staff_payout_period (staff_id, period_from, period_to),
    ADD CONSTRAINT chk_payout_recipient CHECK (
        (driver_id IS NOT NULL AND staff_id IS NULL AND staff_amount_xof IS NULL) OR
        (driver_id IS NULL AND staff_id IS NOT NULL AND staff_amount_xof IS NOT NULL AND staff_amount_xof > 0)
    );
