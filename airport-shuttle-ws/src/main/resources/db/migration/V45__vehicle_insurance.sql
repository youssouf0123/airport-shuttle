ALTER TABLE vehicle_documents
 ADD is_insurance BOOLEAN NOT NULL DEFAULT FALSE,
 ADD INDEX ix_insurance_version(vehicle_id,is_insurance,id);
-- Recognize unambiguous legacy labels only. Keep other attachments as general documents.
UPDATE vehicle_documents SET is_insurance=TRUE
 WHERE LOWER(TRIM(description)) IN ('insurance','vehicle insurance','car insurance','auto insurance',
 'assurance','assurance auto','assurance véhicule','assurance du véhicule');
