-- Product materials are held in yshop's DB file client under restricted paths.
CREATE TABLE IF NOT EXISTS cocoflash_product_material (
  id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  tenant_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  kind VARCHAR(16) NOT NULL,
  mime_type VARCHAR(64) NOT NULL,
  storage_config_id BIGINT NOT NULL,
  storage_path VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  created_by BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_product_material (tenant_id, product_id, kind),
  CONSTRAINT fk_product_material FOREIGN KEY (product_id) REFERENCES cocoflash_catalog_product(product_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS cocoflash_product_history (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  actor_id BIGINT NOT NULL,
  action VARCHAR(16) NOT NULL,
  previous_version BIGINT UNSIGNED NOT NULL,
  new_version BIGINT UNSIGNED NOT NULL,
  before_json JSON NOT NULL,
  after_json JSON NOT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_product_history (tenant_id, product_id, id),
  CONSTRAINT fk_product_history FOREIGN KEY (product_id) REFERENCES cocoflash_catalog_product(product_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
