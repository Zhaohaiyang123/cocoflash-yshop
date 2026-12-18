-- An explicit buyer action. This never changes carrier or warehouse facts.
CREATE TABLE IF NOT EXISTS cocoflash_buyer_receipt (
 tenant_id BIGINT NOT NULL,
 member_id BIGINT NOT NULL,
 order_no VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 shipment_version CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 confirmed_ms BIGINT NOT NULL,
 score TINYINT DEFAULT NULL,
 review_comment VARCHAR(500) DEFAULT NULL,
 reviewed_ms BIGINT DEFAULT NULL,
 PRIMARY KEY (tenant_id,member_id,order_no),
 CHECK (score IS NULL OR score BETWEEN 1 AND 5)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
