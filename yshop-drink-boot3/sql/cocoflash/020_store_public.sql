CREATE TABLE IF NOT EXISTS cocoflash_store_public (
 tenant_id BIGINT NOT NULL PRIMARY KEY, version BIGINT NOT NULL DEFAULT 0,
 draft_json JSON NULL, published_json JSON NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS cocoflash_store_public_file (
 id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
 tenant_id BIGINT NOT NULL, mime_type VARCHAR(64) NOT NULL, storage_config_id BIGINT NOT NULL,
 storage_path VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 created_by BIGINT NOT NULL, created_at DATETIME(3) NOT NULL,
 KEY ix_store_public_file_tenant(tenant_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS cocoflash_store_public_history (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL,
 version BIGINT NOT NULL, actor_id BIGINT NOT NULL, action VARCHAR(16) NOT NULL,
 content_json JSON NOT NULL, created_at DATETIME(3) NOT NULL,
 UNIQUE KEY uk_store_public_version(tenant_id,version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
