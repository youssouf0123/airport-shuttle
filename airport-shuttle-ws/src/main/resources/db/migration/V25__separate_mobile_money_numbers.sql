ALTER TABLE passenger_payment_preferences
    ADD COLUMN orange_phone VARCHAR(30) NOT NULL DEFAULT '',
    ADD COLUMN wave_phone VARCHAR(30) NOT NULL DEFAULT '',
    ADD COLUMN moov_phone VARCHAR(30) NOT NULL DEFAULT '';

UPDATE passenger_payment_preferences
SET orange_phone = CASE WHEN provider = 'ORANGE_MONEY' THEN phone ELSE orange_phone END,
    wave_phone = CASE WHEN provider = 'WAVE' THEN phone ELSE wave_phone END,
    moov_phone = CASE WHEN provider = 'MOOV_MONEY' THEN phone ELSE moov_phone END;
