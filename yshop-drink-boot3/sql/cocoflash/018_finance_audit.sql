-- Only financial discrepancy transitions and assignments are copied here.
-- Existing generic operational audit is preserved, never guessed or reclassified.
CREATE TABLE IF NOT EXISTS cocoflash_desk_finance_audit (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 tenant_id BIGINT NOT NULL, order_no VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 kind VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 issue_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 actor_id BIGINT NOT NULL, action VARCHAR(40) NOT NULL, reason VARCHAR(500) NOT NULL,
 before_state VARCHAR(40) NOT NULL, after_state VARCHAR(40) NOT NULL,
 amount_fen BIGINT DEFAULT NULL, expected_fen BIGINT DEFAULT NULL, currency CHAR(3) DEFAULT NULL,
 created_at DATETIME(3) NOT NULL,
 KEY ix_finance_audit_order (tenant_id,order_no,id)
) ENGINE=InnoDB;

-- Preserve records written by the earlier local 018 draft without fabricating amounts.
DROP PROCEDURE IF EXISTS cocoflash_upgrade_finance_audit_018;
DELIMITER //
CREATE PROCEDURE cocoflash_upgrade_finance_audit_018()
BEGIN
 IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_desk_finance_audit' AND column_name='amount_fen') THEN
  ALTER TABLE cocoflash_desk_finance_audit ADD COLUMN amount_fen BIGINT DEFAULT NULL;
 END IF;
 IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_desk_finance_audit' AND column_name='expected_fen') THEN
  ALTER TABLE cocoflash_desk_finance_audit ADD COLUMN expected_fen BIGINT DEFAULT NULL;
 END IF;
 IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_desk_finance_audit' AND column_name='currency') THEN
  ALTER TABLE cocoflash_desk_finance_audit ADD COLUMN currency CHAR(3) DEFAULT NULL;
 END IF;
END//
DELIMITER ;
CALL cocoflash_upgrade_finance_audit_018();
DROP PROCEDURE cocoflash_upgrade_finance_audit_018;
