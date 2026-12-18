-- Checkout rules and buyer-owned quotes. No inventory is maintained here.
CREATE TABLE IF NOT EXISTS cocoflash_checkout_rule (
  tenant_id BIGINT NOT NULL PRIMARY KEY,
  version BIGINT NOT NULL,
  wholesale_minimum INT UNSIGNED NOT NULL,
  freight_fen INT UNSIGNED NOT NULL,
  updated_by BIGINT NOT NULL,
  updated_at DATETIME(3) NOT NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS cocoflash_checkout_quote (
  id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  request_json JSON NOT NULL,
  snapshot_json JSON NOT NULL,
  created_at DATETIME(3) NOT NULL,
  KEY ix_checkout_quote_owner (tenant_id, member_id, created_at)
) ENGINE=InnoDB;
