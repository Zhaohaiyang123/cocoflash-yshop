-- Per-parcel intake and one staff attestation. Never overwrite logistics facts.
CREATE TABLE IF NOT EXISTS cocoflash_after_sale_signature (
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 parcel_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 order_no VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 tracking_no VARCHAR(128) NOT NULL,
 dispatched_ms BIGINT NOT NULL, submitted_ms BIGINT NOT NULL,
 submitted_date DATE NOT NULL, return_days INT NOT NULL,
 signed_date DATE DEFAULT NULL, proof_type VARCHAR(32) DEFAULT NULL,
 reason VARCHAR(500) DEFAULT NULL, actor_id BIGINT DEFAULT NULL,
 verified_at DATETIME(3) DEFAULT NULL, decision_version BIGINT DEFAULT NULL,
 PRIMARY KEY (after_sale_no,parcel_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
