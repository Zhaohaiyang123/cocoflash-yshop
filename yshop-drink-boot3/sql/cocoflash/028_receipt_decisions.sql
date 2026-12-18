-- Immutable receipt authority and refund initiation binding; no historical backfill.
SET @receipt_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale' AND column_name='active_receipt_event_id')=0, 'ALTER TABLE cocoflash_after_sale ADD COLUMN active_receipt_event_id BIGINT DEFAULT NULL', 'SELECT 1');
PREPARE receipt_stmt FROM @receipt_ddl;
EXECUTE receipt_stmt;
DEALLOCATE PREPARE receipt_stmt;
SET @receipt_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale_event' AND column_name='receipt_hash')=0, 'ALTER TABLE cocoflash_after_sale_event ADD COLUMN receipt_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL', 'SELECT 1');
PREPARE receipt_stmt FROM @receipt_ddl;
EXECUTE receipt_stmt;
DEALLOCATE PREPARE receipt_stmt;
SET @receipt_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale_event' AND column_name='receipt_boxes')=0, 'ALTER TABLE cocoflash_after_sale_event ADD COLUMN receipt_boxes BIGINT DEFAULT NULL', 'SELECT 1');
PREPARE receipt_stmt FROM @receipt_ddl;
EXECUTE receipt_stmt;
DEALLOCATE PREPARE receipt_stmt;
SET @receipt_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale_event' AND column_name='receipt_event_id')=0, 'ALTER TABLE cocoflash_after_sale_event ADD COLUMN receipt_event_id BIGINT DEFAULT NULL', 'SELECT 1');
PREPARE receipt_stmt FROM @receipt_ddl;
EXECUTE receipt_stmt;
DEALLOCATE PREPARE receipt_stmt;
