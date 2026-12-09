ALTER TABLE trip_transactions ADD COLUMN payment_id BIGINT NULL,
 ADD CONSTRAINT fk_refund_payment FOREIGN KEY(payment_id) REFERENCES trip_transactions(id);
UPDATE trip_transactions r JOIN trip_transactions p
 ON p.trip_id=r.trip_id AND p.provider=r.provider AND p.reference=r.reference
 SET r.payment_id=p.id WHERE r.kind='REFUND' AND p.kind='PAYMENT' AND p.status='CONFIRMED';
