-- Independent local warehouse simulator. No production vendor writes.
CREATE TABLE IF NOT EXISTS cocoflash_mock_shipment_job (
 order_no VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 handoff_no VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 read_complete BOOLEAN NOT NULL DEFAULT FALSE
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_mock_parcel (
 parcel_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 order_no VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 handoff_no VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 carrier VARCHAR(128), tracking_no VARCHAR(128), printed_at DATETIME(3),
 dispatched_at DATETIME(3), picked_up_at DATETIME(3), signed_at DATETIME(3),
 KEY ix_mock_parcel_order (order_no)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_mock_parcel_line (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 parcel_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 line_id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 erp_instance VARBINARY(128) NOT NULL, erp_sku_id VARBINARY(255) NOT NULL,
 boxes INT NOT NULL, lot VARCHAR(128), KEY ix_mock_parcel_line (parcel_id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_shipment_proven (
 order_no VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 snapshot_json MEDIUMTEXT NOT NULL
) ENGINE=InnoDB;
