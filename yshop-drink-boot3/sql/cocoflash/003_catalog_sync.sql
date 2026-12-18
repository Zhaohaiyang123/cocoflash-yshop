-- Apply after 002. Statements can be retried if a DDL operation was interrupted.
DROP PROCEDURE IF EXISTS cocoflash_migrate_003;
DELIMITER //
CREATE PROCEDURE cocoflash_migrate_003()
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND ((table_name='cocoflash_catalog_product' AND column_name IN ('source_instance','source_scope')
              AND (column_type <> 'varbinary(128)' OR is_nullable <> 'NO'
                OR column_default IS NULL
                OR (column_name='source_instance' AND UPPER(column_default) <> '0X6C6F63616C2D73796E746865746963')
                OR (column_name='source_scope' AND UPPER(column_default) <> '0X6C6F63616C2D616C6C')))
          OR (table_name IN ('cocoflash_catalog_product','cocoflash_catalog_sku') AND column_name='source_display_code'
              AND (column_type <> 'varchar(255)' OR is_nullable <> 'NO' OR column_default IS NULL OR column_default <> '')))) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Catalog sync schema does not match migration 003';
    END IF;
    IF EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
        AND table_name='cocoflash_catalog_product' AND index_name='uk_catalog_source_identity'
        GROUP BY index_name HAVING MAX(non_unique) <> 0
          OR GROUP_CONCAT(column_name ORDER BY seq_in_index SEPARATOR ',') <> 'tenant_id,source_instance,source_scope,source_code') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Catalog source identity index does not match migration 003';
    END IF;
    IF EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
        AND table_name='cocoflash_catalog_sync_scope' AND index_name='PRIMARY'
        GROUP BY index_name HAVING GROUP_CONCAT(column_name ORDER BY seq_in_index SEPARATOR ',') <> 'tenant_id,source_instance') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Catalog source scope index does not match migration 003';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_catalog_product' AND column_name='source_instance') THEN
        ALTER TABLE cocoflash_catalog_product ADD COLUMN source_instance varbinary(128) NOT NULL DEFAULT 'local-synthetic';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_catalog_product' AND column_name='source_scope') THEN
        ALTER TABLE cocoflash_catalog_product ADD COLUMN source_scope varbinary(128) NOT NULL DEFAULT 'local-all';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_catalog_product' AND column_name='source_display_code') THEN
        ALTER TABLE cocoflash_catalog_product ADD COLUMN source_display_code varchar(255) NOT NULL DEFAULT '';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_catalog_sku' AND column_name='source_display_code') THEN
        ALTER TABLE cocoflash_catalog_sku ADD COLUMN source_display_code varchar(255) NOT NULL DEFAULT '';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='cocoflash_catalog_product' AND index_name='uk_catalog_source_identity') THEN
        ALTER TABLE cocoflash_catalog_product ADD UNIQUE KEY uk_catalog_source_identity (tenant_id, source_instance, source_scope, source_code);
    END IF;
    IF EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='cocoflash_catalog_product' AND index_name='uk_catalog_tenant_source') THEN
        ALTER TABLE cocoflash_catalog_product DROP INDEX uk_catalog_tenant_source;
    END IF;
END//
DELIMITER ;
CALL cocoflash_migrate_003();
DROP PROCEDURE cocoflash_migrate_003;

UPDATE cocoflash_catalog_product SET source_display_code=CONVERT(source_code USING utf8mb4)
WHERE source_display_code='';
UPDATE cocoflash_catalog_sku s JOIN cocoflash_erp_sku_identity i ON i.sku_id=s.sku_id
SET s.source_display_code=CONVERT(i.erp_sku_id USING utf8mb4)
WHERE s.source_display_code='';

CREATE TABLE IF NOT EXISTS cocoflash_catalog_sync_scope (
    tenant_id bigint NOT NULL,
    source_instance varbinary(128) NOT NULL,
    source_scope varbinary(128) NOT NULL,
    last_success_id bigint DEFAULT NULL,
    PRIMARY KEY (tenant_id, source_instance)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS cocoflash_catalog_sync_run (
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_id bigint NOT NULL,
    source_instance varbinary(128) NOT NULL,
    source_scope varbinary(128) NOT NULL,
    started_at datetime(3) NOT NULL,
    completed_at datetime(3) DEFAULT NULL,
    state varchar(20) NOT NULL,
    reason varchar(255) NOT NULL DEFAULT '',
    affected json NOT NULL,
    products int DEFAULT NULL,
    skus int DEFAULT NULL,
    issues int DEFAULT NULL,
    PRIMARY KEY (id),
    KEY ix_catalog_sync_scope (tenant_id, source_instance, source_scope, id)
) ENGINE=InnoDB;
