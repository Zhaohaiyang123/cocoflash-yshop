-- Local vendor simulator inputs and immutable observed evidence; never customer-writable.
CREATE TABLE IF NOT EXISTS cocoflash_mock_return_receipt_item (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 line_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 parcel_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '',
 erp_instance VARBINARY(128) NOT NULL, erp_sku_id VARBINARY(255) NOT NULL,
 boxes INT NOT NULL, lot VARCHAR(128) NOT NULL, result VARCHAR(32) NOT NULL,
 KEY ix_return_receipt_case (after_sale_no,line_id,parcel_id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_return_receipt_evidence (
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 evidence_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 evidence_json JSON NOT NULL, observed_at DATETIME(3) NOT NULL,
 PRIMARY KEY (after_sale_no,evidence_hash)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_mock_return_resolution (
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 evidence_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 decision VARCHAR(32) NOT NULL, approved_fen BIGINT NOT NULL, reason VARCHAR(500) NOT NULL,
 PRIMARY KEY (after_sale_no,evidence_hash)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_mock_return_resolution_line (
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 evidence_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 line_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 parcel_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '',
 lot VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '',
 boxes INT NOT NULL,
 PRIMARY KEY (after_sale_no,evidence_hash,line_id,parcel_id,lot)
) ENGINE=InnoDB;
-- Older local 014 records lacked a lot. Preserve them with an empty, explicitly
-- unverified lot; application validation will not treat those rows as approval.
DROP PROCEDURE IF EXISTS cocoflash_upgrade_receipt_014;
DELIMITER //
CREATE PROCEDURE cocoflash_upgrade_receipt_014()
BEGIN
 IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
                AND table_name='cocoflash_mock_return_resolution_line' AND column_name='lot') THEN
  ALTER TABLE cocoflash_mock_return_resolution_line
    ADD COLUMN lot VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '' AFTER parcel_id,
    DROP PRIMARY KEY, ADD PRIMARY KEY (after_sale_no,evidence_hash,line_id,parcel_id,lot);
 END IF;
END//
DELIMITER ;
CALL cocoflash_upgrade_receipt_014();
DROP PROCEDURE cocoflash_upgrade_receipt_014;
CREATE TABLE IF NOT EXISTS cocoflash_return_effective_line (
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 line_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 parcel_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '',
 boxes INT NOT NULL,
 PRIMARY KEY (after_sale_no,line_id,parcel_id)
) ENGINE=InnoDB;
