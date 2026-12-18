-- Mall-owned presentation and last complete local-source snapshot.
-- Apply after 001_erp_sku_identity.sql. These tables do not own real inventory.
CREATE TABLE IF NOT EXISTS `cocoflash_catalog_product` (
  `product_id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `source_code` varbinary(255) NOT NULL,
  `version` bigint unsigned NOT NULL DEFAULT 0,
  `ever_published` boolean NOT NULL DEFAULT FALSE,
  `display_name` varchar(255) NOT NULL,
  `description` text NOT NULL,
  `image` varchar(1024) NOT NULL,
  `category` varchar(255) NOT NULL,
  `sort` int NOT NULL DEFAULT 0,
  `registration_required` boolean NOT NULL,
  `registration_number` varchar(255) NOT NULL DEFAULT '',
  `registration_document_url` varchar(1024) NOT NULL DEFAULT '',
  `registration_valid_until` date DEFAULT NULL,
  `dimensions` json NOT NULL,
  `synced_at` datetime(3) NOT NULL,
  PRIMARY KEY (`product_id`),
  UNIQUE KEY `uk_catalog_tenant_source` (`tenant_id`, `source_code`),
  CONSTRAINT `fk_catalog_product` FOREIGN KEY (`product_id`) REFERENCES `yshop_store_product` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `cocoflash_catalog_sku` (
  `sku_id` bigint unsigned NOT NULL,
  `product_id` bigint NOT NULL,
  `barcode` varchar(255) DEFAULT NULL,
  `values_json` json NOT NULL,
  `available_boxes` int unsigned DEFAULT NULL,
  `active` boolean NOT NULL,
  `published` boolean NOT NULL DEFAULT FALSE,
  `retail_fen` int unsigned DEFAULT NULL,
  `store_fen` int unsigned DEFAULT NULL,
  `wholesale_fen` int unsigned DEFAULT NULL,
  `issues` json NOT NULL,
  PRIMARY KEY (`sku_id`),
  KEY `ix_catalog_sku_product` (`product_id`),
  CONSTRAINT `fk_catalog_sku_identity` FOREIGN KEY (`sku_id`) REFERENCES `cocoflash_erp_sku_identity` (`sku_id`),
  CONSTRAINT `fk_catalog_sku_product` FOREIGN KEY (`product_id`) REFERENCES `cocoflash_catalog_product` (`product_id`),
  CONSTRAINT `chk_catalog_retail_fen` CHECK (`retail_fen` IS NULL OR `retail_fen` > 0),
  CONSTRAINT `chk_catalog_store_fen` CHECK (`store_fen` IS NULL OR `store_fen` > 0),
  CONSTRAINT `chk_catalog_wholesale_fen` CHECK (`wholesale_fen` IS NULL OR `wholesale_fen` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
