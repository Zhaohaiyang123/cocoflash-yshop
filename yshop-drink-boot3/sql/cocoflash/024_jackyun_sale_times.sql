-- First durable observations, not supplier-provided event times. Safe on reapplication.
SET @held_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_jky_sale' AND column_name='held_observed_at')=0, 'ALTER TABLE cocoflash_jky_sale ADD COLUMN held_observed_at DATETIME(3) NULL', 'SELECT 1');
PREPARE held_stmt FROM @held_ddl;
EXECUTE held_stmt;
DEALLOCATE PREPARE held_stmt;
SET @wms_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_jky_sale' AND column_name='wms_observed_at')=0, 'ALTER TABLE cocoflash_jky_sale ADD COLUMN wms_observed_at DATETIME(3) NULL', 'SELECT 1');
PREPARE wms_stmt FROM @wms_ddl;
EXECUTE wms_stmt;
DEALLOCATE PREPARE wms_stmt;
SET @partial_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_jky_sale' AND column_name='partial_observation_json')=0, 'ALTER TABLE cocoflash_jky_sale ADD COLUMN partial_observation_json JSON NULL', 'SELECT 1');
PREPARE partial_stmt FROM @partial_ddl;
EXECUTE partial_stmt;
DEALLOCATE PREPARE partial_stmt;
