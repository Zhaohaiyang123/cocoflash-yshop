-- Independent witness recorded atomically with a scoped WMS confirmation. No historical backfill.
CREATE TABLE IF NOT EXISTS cocoflash_jky_wms_receipt (
 source_no VARCHAR(19) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 trade_no VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 trade_id VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 job_no VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 observed_at DATETIME(3) NOT NULL,
 UNIQUE KEY uk_jky_wms_receipt_job (job_no),
 FOREIGN KEY (source_no) REFERENCES cocoflash_jky_sale(source_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
