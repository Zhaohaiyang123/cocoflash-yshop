-- Durable synthetic test-company sales. No finance or local stock mutation.
CREATE TABLE IF NOT EXISTS cocoflash_jky_sale (
 source_no VARCHAR(19) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 order_json JSON NOT NULL,
 baseline_json JSON NULL,
 observation_json JSON NULL,
 preflight_owner CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
 active_action VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL,
 phase VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 wms_job_no VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NULL,
 trade_no VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NULL,
 trade_id VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NULL,
 isolation_marker VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 UNIQUE KEY uk_jky_job_no (wms_job_no), UNIQUE KEY uk_jky_trade_no (trade_no), UNIQUE KEY uk_jky_trade_id (trade_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS cocoflash_jky_sale_sku_guard (
 sku_id VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 owner_source VARCHAR(19) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 FOREIGN KEY (owner_source) REFERENCES cocoflash_jky_sale(source_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS cocoflash_jky_sale_command (
 source_no VARCHAR(19) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 action VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 actor_id VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 owner_token CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 claimed_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(source_no, action), UNIQUE KEY uk_jky_command_owner(owner_token),
 FOREIGN KEY (source_no) REFERENCES cocoflash_jky_sale(source_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
