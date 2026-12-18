-- Retained provider shipment evidence, without address or payment information.
CREATE TABLE IF NOT EXISTS cocoflash_jky_shipment_book (
  order_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  scope_json JSON NOT NULL,
  next_run BIGINT NOT NULL DEFAULT 0,
  applied_run BIGINT NOT NULL DEFAULT 0,
  attempt_json JSON NULL,
  evidence_json JSON NULL,
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  KEY ix_jky_book_member (tenant_id, member_id, order_no)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_jky_shipment_tracking (
  tenant_id BIGINT NOT NULL,
  tracking VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
  order_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  pack_no VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
  PRIMARY KEY (tenant_id, tracking),
  KEY ix_jky_tracking_order (order_no),
  FOREIGN KEY (order_no) REFERENCES cocoflash_jky_shipment_book(order_no)
) ENGINE=InnoDB;
-- Serialize tracking ownership decisions within a tenant, including absent keys.
CREATE TABLE IF NOT EXISTS cocoflash_jky_shipment_tracking_guard (
  tenant_id BIGINT NOT NULL PRIMARY KEY
) ENGINE=InnoDB;
