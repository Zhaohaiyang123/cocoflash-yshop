-- Existing products and quotes retain an explicitly unknown classification.
DROP PROCEDURE IF EXISTS cocoflash_upgrade_retail_notice_019;
DELIMITER //
CREATE PROCEDURE cocoflash_upgrade_retail_notice_019()
BEGIN
 IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_catalog_product' AND column_name='retail_product_kind') THEN
  ALTER TABLE cocoflash_catalog_product ADD COLUMN retail_product_kind VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN';
 END IF;
 IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_checkout_quote' AND column_name='retail_notice_policy') THEN
  ALTER TABLE cocoflash_checkout_quote ADD COLUMN retail_notice_policy VARCHAR(24) DEFAULT NULL;
 END IF;
END//
DELIMITER ;
CALL cocoflash_upgrade_retail_notice_019();
DROP PROCEDURE cocoflash_upgrade_retail_notice_019;
CREATE TABLE IF NOT EXISTS cocoflash_retail_lens_consent (
 order_no VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
 tenant_id BIGINT NOT NULL, member_id BIGINT NOT NULL, quote_id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 notice_version VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 notice_text TEXT NOT NULL, accepted_at DATETIME(3) NOT NULL,
 KEY ix_retail_lens_consent_owner (tenant_id,member_id,order_no)
) ENGINE=InnoDB;
