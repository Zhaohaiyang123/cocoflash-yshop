-- Store decisions and refund initiation are separate, durable actions.
SET @after_sale_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale' AND column_name='binding_hash')=0, 'ALTER TABLE cocoflash_after_sale ADD COLUMN binding_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL', 'SELECT 1');
PREPARE after_sale_stmt FROM @after_sale_ddl;
EXECUTE after_sale_stmt;
DEALLOCATE PREPARE after_sale_stmt;
SET @after_sale_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale' AND column_name='return_address')=0, 'ALTER TABLE cocoflash_after_sale ADD COLUMN return_address VARCHAR(500) DEFAULT NULL', 'SELECT 1');
PREPARE after_sale_stmt FROM @after_sale_ddl;
EXECUTE after_sale_stmt;
DEALLOCATE PREPARE after_sale_stmt;
SET @after_sale_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale' AND column_name='review_actor')=0, 'ALTER TABLE cocoflash_after_sale ADD COLUMN review_actor BIGINT DEFAULT NULL', 'SELECT 1');
PREPARE after_sale_stmt FROM @after_sale_ddl;
EXECUTE after_sale_stmt;
DEALLOCATE PREPARE after_sale_stmt;
SET @after_sale_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale' AND column_name='reviewed_at')=0, 'ALTER TABLE cocoflash_after_sale ADD COLUMN reviewed_at DATETIME(3) DEFAULT NULL', 'SELECT 1');
PREPARE after_sale_stmt FROM @after_sale_ddl;
EXECUTE after_sale_stmt;
DEALLOCATE PREPARE after_sale_stmt;
SET @after_sale_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale' AND column_name='receipt_verified_at')=0, 'ALTER TABLE cocoflash_after_sale ADD COLUMN receipt_verified_at DATETIME(3) DEFAULT NULL', 'SELECT 1');
PREPARE after_sale_stmt FROM @after_sale_ddl;
EXECUTE after_sale_stmt;
DEALLOCATE PREPARE after_sale_stmt;
SET @after_sale_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale' AND column_name='refund_actor')=0, 'ALTER TABLE cocoflash_after_sale ADD COLUMN refund_actor BIGINT DEFAULT NULL', 'SELECT 1');
PREPARE after_sale_stmt FROM @after_sale_ddl;
EXECUTE after_sale_stmt;
DEALLOCATE PREPARE after_sale_stmt;
SET @after_sale_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale' AND column_name='refund_requested_at')=0, 'ALTER TABLE cocoflash_after_sale ADD COLUMN refund_requested_at DATETIME(3) DEFAULT NULL', 'SELECT 1');
PREPARE after_sale_stmt FROM @after_sale_ddl;
EXECUTE after_sale_stmt;
DEALLOCATE PREPARE after_sale_stmt;
SET @after_sale_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale' AND column_name='receipt_reason')=0, 'ALTER TABLE cocoflash_after_sale ADD COLUMN receipt_reason VARCHAR(500) DEFAULT NULL', 'SELECT 1');
PREPARE after_sale_stmt FROM @after_sale_ddl;
EXECUTE after_sale_stmt;
DEALLOCATE PREPARE after_sale_stmt;
SET @after_sale_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale' AND column_name='refund_reason')=0, 'ALTER TABLE cocoflash_after_sale ADD COLUMN refund_reason VARCHAR(500) DEFAULT NULL', 'SELECT 1');
PREPARE after_sale_stmt FROM @after_sale_ddl;
EXECUTE after_sale_stmt;
DEALLOCATE PREPARE after_sale_stmt;
SET @after_sale_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale' AND column_name='review_amount_fen')=0, 'ALTER TABLE cocoflash_after_sale ADD COLUMN review_amount_fen BIGINT DEFAULT NULL', 'SELECT 1');
PREPARE after_sale_stmt FROM @after_sale_ddl;
EXECUTE after_sale_stmt;
DEALLOCATE PREPARE after_sale_stmt;
SET @after_sale_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_after_sale' AND column_name='receipt_hash')=0, 'ALTER TABLE cocoflash_after_sale ADD COLUMN receipt_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL', 'SELECT 1');
PREPARE after_sale_stmt FROM @after_sale_ddl;
EXECUTE after_sale_stmt;
DEALLOCATE PREPARE after_sale_stmt;
CREATE TABLE IF NOT EXISTS cocoflash_after_sale_event (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 action VARCHAR(32) NOT NULL, actor_id BIGINT NOT NULL,
 reason VARCHAR(500) NOT NULL DEFAULT '', amount_fen BIGINT NOT NULL,
 created_at DATETIME(3) NOT NULL, KEY ix_after_sale_event (after_sale_no,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS cocoflash_after_sale_resolution (
 after_sale_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 evidence_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 lines_json JSON NOT NULL, amount_fen BIGINT NOT NULL, actor_id BIGINT NOT NULL,
 reason VARCHAR(500) NOT NULL, created_at DATETIME(3) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS cocoflash_after_sale_rejection (
 tenant_id BIGINT NOT NULL, member_id BIGINT NOT NULL,
 request_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 order_no VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 reason VARCHAR(500) NOT NULL, created_at DATETIME(3) NOT NULL,
 PRIMARY KEY (tenant_id,member_id,request_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show,deleted)
SELECT '售后处理','',2,44,p.parent_id,'after-sales','ep:service','mall/order/cocoflash/afterSales/index','CocoflashAfterSales',0,1,1,1,0
FROM system_menu p WHERE p.component='mall/order/cocoflash/desk/index' AND p.deleted=0
AND NOT EXISTS (SELECT 1 FROM system_menu x WHERE x.component='mall/order/cocoflash/afterSales/index' AND x.deleted=0) LIMIT 1;
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show,deleted)
SELECT '查看售后','cocoflash:after-sale:query',3,1,p.id,'','','','',0,0,0,0,0 FROM system_menu p
WHERE p.component='mall/order/cocoflash/afterSales/index' AND p.deleted=0 AND NOT EXISTS (SELECT 1 FROM system_menu x WHERE x.permission='cocoflash:after-sale:query' AND x.deleted=0) LIMIT 1;
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show,deleted)
SELECT '审核售后','cocoflash:after-sale:review',3,2,p.id,'','','','',0,0,0,0,0 FROM system_menu p
WHERE p.component='mall/order/cocoflash/afterSales/index' AND p.deleted=0 AND NOT EXISTS (SELECT 1 FROM system_menu x WHERE x.permission='cocoflash:after-sale:review' AND x.deleted=0) LIMIT 1;
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show,deleted)
SELECT '发起退款','cocoflash:after-sale:refund',3,3,p.id,'','','','',0,0,0,0,0 FROM system_menu p
WHERE p.component='mall/order/cocoflash/afterSales/index' AND p.deleted=0 AND NOT EXISTS (SELECT 1 FROM system_menu x WHERE x.permission='cocoflash:after-sale:refund' AND x.deleted=0) LIMIT 1;
