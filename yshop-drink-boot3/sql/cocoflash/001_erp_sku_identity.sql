-- Apply through apply_identity.py, which validates the resulting table definition.
-- Unknown mappings have no row. Values are opaque, exact bytes, scoped by ERP instance.
CREATE TABLE IF NOT EXISTS `cocoflash_erp_sku_identity` (
  `sku_id` bigint unsigned NOT NULL,
  `erp_instance` varbinary(128) NOT NULL,
  `erp_sku_id` varbinary(255) NOT NULL,
  PRIMARY KEY (`sku_id`),
  UNIQUE KEY `uk_erp_instance_sku` (`erp_instance`, `erp_sku_id`),
  CONSTRAINT `fk_erp_identity_sku` FOREIGN KEY (`sku_id`)
    REFERENCES `yshop_store_product_attr_value` (`id`),
  CONSTRAINT `chk_erp_instance_nonempty` CHECK (OCTET_LENGTH(TRIM(`erp_instance`)) > 0),
  CONSTRAINT `chk_erp_sku_nonempty` CHECK (OCTET_LENGTH(TRIM(`erp_sku_id`)) > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
