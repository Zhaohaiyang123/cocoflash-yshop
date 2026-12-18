-- Supplier-issued identifiers for newly created synthetic sales only.
-- Historic rows remain unknown until an authoritative source supplies an identifier.
CREATE TABLE IF NOT EXISTS cocoflash_mock_sale_identity (
  order_no VARCHAR(64) NOT NULL,
  supplier_sale_id VARCHAR(64) NOT NULL,
  PRIMARY KEY (order_no),
  UNIQUE KEY uk_mock_supplier_sale_id (supplier_sale_id)
) ENGINE=InnoDB;

-- Local diagnostic snapshots and leases never replace the supplier or merchant records.
CREATE TABLE IF NOT EXISTS cocoflash_desk_exception (
 tenant_id BIGINT NOT NULL, order_no VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 kind VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 issue_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '',
 state VARCHAR(20) NOT NULL, reason VARCHAR(500) NOT NULL, next_action VARCHAR(500) NOT NULL DEFAULT '', source_ref VARCHAR(128) DEFAULT NULL,
 owner_id BIGINT DEFAULT NULL, first_seen DATETIME(3) NOT NULL, last_checked DATETIME(3) NOT NULL,
 PRIMARY KEY (tenant_id,order_no,kind,issue_key), KEY ix_desk_exception_open (tenant_id,state,last_checked)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_desk_audit (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL, actor_id BIGINT NOT NULL,
 order_no VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 action VARCHAR(40) NOT NULL, reason VARCHAR(500) NOT NULL,
 before_state VARCHAR(40) NOT NULL, after_state VARCHAR(40) NOT NULL, created_at DATETIME(3) NOT NULL,
 KEY ix_desk_audit_order (tenant_id,order_no,id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_recovery_lease (
 tenant_id BIGINT NOT NULL, kind VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 target VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 token CHAR(32) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
 expires_at DATETIME(3) DEFAULT NULL, last_attempt DATETIME(3) DEFAULT NULL,
 PRIMARY KEY (tenant_id,kind,target), KEY ix_recovery_due (tenant_id,last_attempt)
) ENGINE=InnoDB;
-- These are permission buttons only. They grant nothing to existing roles.
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show,deleted)
SELECT '对账查询','cocoflash:ledger:finance',3,90,p.id,'','','','',0,0,0,0,0
FROM system_menu b JOIN system_menu p ON p.id=b.parent_id AND p.deleted=0
WHERE b.permission='order:store-order:query' AND b.deleted=0
AND NOT EXISTS (SELECT 1 FROM system_menu x WHERE x.permission='cocoflash:ledger:finance' AND x.deleted=0) LIMIT 1;
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show,deleted)
SELECT '订单补办','cocoflash:ledger:recover',3,91,p.id,'','','','',0,0,0,0,0
FROM system_menu b JOIN system_menu p ON p.id=b.parent_id AND p.deleted=0
WHERE b.permission='order:store-order:query' AND b.deleted=0
AND NOT EXISTS (SELECT 1 FROM system_menu x WHERE x.permission='cocoflash:ledger:recover' AND x.deleted=0) LIMIT 1;

-- Preserve earlier 016 observations while adding an explicit next safe action.
DROP PROCEDURE IF EXISTS cocoflash_upgrade_desk_016;
DELIMITER //
CREATE PROCEDURE cocoflash_upgrade_desk_016()
BEGIN
 IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_desk_exception' AND column_name='next_action') THEN
  ALTER TABLE cocoflash_desk_exception ADD COLUMN next_action VARCHAR(500) NOT NULL DEFAULT '' AFTER reason;
 END IF;
END//
DELIMITER ;
CALL cocoflash_upgrade_desk_016();
DROP PROCEDURE cocoflash_upgrade_desk_016;
