-- Mall-owned category settings. Category records themselves remain in yshop.
CREATE TABLE IF NOT EXISTS cocoflash_catalog_category_scope (
  tenant_id BIGINT NOT NULL,
  shop_id INT NOT NULL,
  PRIMARY KEY (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS cocoflash_catalog_category (
  category_id BIGINT NOT NULL,
  tenant_id BIGINT NOT NULL,
  shop_id INT NOT NULL,
  version BIGINT UNSIGNED NOT NULL DEFAULT 0,
  filter_keys JSON NOT NULL,
  PRIMARY KEY (category_id),
  KEY ix_cocoflash_category_scope (tenant_id, shop_id),
  CONSTRAINT fk_cocoflash_yshop_category FOREIGN KEY (category_id)
    REFERENCES yshop_store_product_category (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
