ALTER TABLE driver_payouts
    ADD COLUMN generated_reference VARCHAR(40) NULL,
    ADD UNIQUE KEY uq_driver_payout_generated_reference (generated_reference);
