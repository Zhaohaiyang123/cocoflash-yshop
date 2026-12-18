-- Local ordinary after-sales facts. Vendor decisions are populated only by an isolated fixture.
CREATE TABLE IF NOT EXISTS cocoflash_after_sale (
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 order_no VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 tenant_id BIGINT NOT NULL, member_id BIGINT NOT NULL,
 request_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 remedy VARCHAR(20) NOT NULL, reason_code VARCHAR(32) NOT NULL, details VARCHAR(500) NOT NULL, sealed BOOLEAN DEFAULT NULL,
 state VARCHAR(32) NOT NULL, decision_reason VARCHAR(500) NOT NULL DEFAULT '',
 reserved_fen BIGINT NOT NULL, approved_fen BIGINT DEFAULT NULL, approved_remedy VARCHAR(20) DEFAULT NULL, refund_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 tracking_no VARCHAR(128) DEFAULT NULL, created_at DATETIME(3) NOT NULL, updated_at DATETIME(3) NOT NULL,
 UNIQUE KEY uq_after_sale_request (tenant_id, member_id, request_key),
 UNIQUE KEY uq_after_sale_refund (refund_no), KEY ix_after_sale_order (order_no)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_after_sale_line (
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 line_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 parcel_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '',
 boxes INT NOT NULL, unit_fen BIGINT NOT NULL,
 PRIMARY KEY (after_sale_no,line_id,parcel_id), KEY ix_after_line (line_id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_mock_after_sale_decision (
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 decision VARCHAR(20) NOT NULL, reason VARCHAR(500) NOT NULL DEFAULT '',
 approved_fen BIGINT NOT NULL DEFAULT 0
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_mock_after_sale_receipt (
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 line_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 parcel_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '',
 boxes INT NOT NULL, lot VARCHAR(128) NOT NULL, result VARCHAR(32) NOT NULL,
 PRIMARY KEY (after_sale_no,line_id,parcel_id)
) ENGINE=InnoDB;
