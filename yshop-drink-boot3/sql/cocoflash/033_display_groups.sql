-- Store presentation groups refer only to existing supplier articles.
CREATE TABLE IF NOT EXISTS cocoflash_display_group (
 tenant_id BIGINT NOT NULL,
 product_id BIGINT NOT NULL,
 version BIGINT NOT NULL DEFAULT 1,
 dimensions_json JSON NOT NULL,
 PRIMARY KEY (tenant_id, product_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS cocoflash_display_group_member (
 tenant_id BIGINT NOT NULL,
 group_id BIGINT NOT NULL,
 product_id BIGINT NOT NULL,
 PRIMARY KEY (tenant_id, group_id, product_id),
 UNIQUE KEY uk_display_product (tenant_id, product_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS cocoflash_display_group_assignment (
 tenant_id BIGINT NOT NULL,
 group_id BIGINT NOT NULL,
 sku_id BIGINT NOT NULL,
 values_json JSON NOT NULL,
 PRIMARY KEY (tenant_id, group_id, sku_id),
 UNIQUE KEY uk_display_sku (tenant_id, sku_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
