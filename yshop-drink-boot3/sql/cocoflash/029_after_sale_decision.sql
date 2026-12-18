-- Shared, monotonic decision revisions; the case row serializes updates.
CREATE TABLE IF NOT EXISTS cocoflash_after_sale_decision_revision (
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 version BIGINT NOT NULL,
 digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @decision_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale_decision_revision' AND column_name='issued_version')=0, 'ALTER TABLE cocoflash_after_sale_decision_revision ADD COLUMN issued_version BIGINT DEFAULT NULL', 'SELECT 1');
PREPARE decision_stmt FROM @decision_ddl;
EXECUTE decision_stmt;
DEALLOCATE PREPARE decision_stmt;

SET @decision_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale_decision_revision' AND column_name='merchant_observed')=0, 'ALTER TABLE cocoflash_after_sale_decision_revision ADD COLUMN merchant_observed BOOLEAN NOT NULL DEFAULT FALSE', 'SELECT 1');
PREPARE decision_stmt FROM @decision_ddl;
EXECUTE decision_stmt;
DEALLOCATE PREPARE decision_stmt;

-- Independent simulated merchant observation; no inferred historical outcome.
CREATE TABLE IF NOT EXISTS cocoflash_after_sale_terminal_observation (
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 refund_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 amount_fen BIGINT NOT NULL,
 outcome VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
