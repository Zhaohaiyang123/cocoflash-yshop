-- Synthetic local-only warehouse evidence and refund quota; no real ERP inventory.
CREATE TABLE IF NOT EXISTS cocoflash_retail_auto_claim (
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 tenant_id BIGINT NOT NULL, member_id BIGINT NOT NULL, application_month CHAR(7) NOT NULL,
 rule_name VARCHAR(24) NOT NULL, state VARCHAR(24) NOT NULL,
 created_at DATETIME(3) NOT NULL, updated_at DATETIME(3) NOT NULL,
 KEY ix_retail_claim_month (tenant_id,member_id,application_month,state)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_mock_retail_source (
 order_no VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 line_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 erp_instance VARBINARY(128) NOT NULL, erp_sku_id VARBINARY(255) NOT NULL,
 handoff_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 boxes INT NOT NULL, in_stock BOOLEAN NOT NULL, resellable BOOLEAN NOT NULL,
 read_complete BOOLEAN NOT NULL, stop_available BOOLEAN NOT NULL,
 PRIMARY KEY(order_no,line_id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_mock_retail_stop (
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 order_no VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 line_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 boxes INT NOT NULL, outcome VARCHAR(32) NOT NULL,
 created_at DATETIME(3) NOT NULL,
 PRIMARY KEY(after_sale_no,line_id)
) ENGINE=InnoDB;
