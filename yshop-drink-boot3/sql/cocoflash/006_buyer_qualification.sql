-- Buyer qualification and restricted evidence use separate records from public product materials.
CREATE TABLE IF NOT EXISTS cocoflash_buyer_subject (
  id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  member_id BIGINT DEFAULT NULL,
  business_key VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  business_name VARCHAR(255) NOT NULL,
  business_name_key VARCHAR(255) NOT NULL,
  buyer_role VARCHAR(16) NOT NULL,
  business_scope VARCHAR(1000) NOT NULL DEFAULT '',
  proof_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  state VARCHAR(16) NOT NULL,
  valid_until DATE NOT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  UNIQUE KEY uq_buyer_business (tenant_id, business_key),
  UNIQUE KEY uq_buyer_member (tenant_id, member_id),
  UNIQUE KEY uq_buyer_name (tenant_id, business_name_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS cocoflash_buyer_proof (
  id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  member_id BIGINT DEFAULT NULL,
  subject_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  content_type VARCHAR(32) NOT NULL,
  content LONGBLOB NOT NULL,
  created_at DATETIME(3) NOT NULL,
  KEY ix_buyer_proof_owner (tenant_id, member_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS cocoflash_buyer_application (
  id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  version BIGINT NOT NULL,
  buyer_role VARCHAR(16) NOT NULL,
  business_key VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  business_name VARCHAR(255) NOT NULL,
  contact_name VARCHAR(100) NOT NULL,
  contact_phone VARCHAR(32) NOT NULL,
  business_scope VARCHAR(1000) NOT NULL,
  valid_until DATE DEFAULT NULL,
  proof_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  state VARCHAR(16) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  subject_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  UNIQUE KEY uq_buyer_application_member (tenant_id, member_id),
  KEY ix_buyer_application_state (tenant_id, state, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS cocoflash_buyer_review (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  application_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  application_version BIGINT NOT NULL,
  actor_type VARCHAR(16) NOT NULL,
  actor_id BIGINT NOT NULL,
  action VARCHAR(24) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  snapshot JSON DEFAULT NULL,
  created_at DATETIME(3) NOT NULL,
  KEY ix_buyer_review_application (tenant_id, application_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS cocoflash_buyer_proof_ticket (
  token_hash BINARY(32) PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  proof_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  actor_type VARCHAR(16) NOT NULL,
  actor_id BIGINT NOT NULL,
  expires_at DATETIME(3) NOT NULL,
  KEY ix_buyer_proof_ticket_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS cocoflash_buyer_tenant_lock (
  tenant_id BIGINT NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

-- Place the qualification page alongside yshop's existing member user page.
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show,deleted)
SELECT '进货资格审核','',2,30,member_page.parent_id,'qualification','ep:postcard',
       'member/cocoflash/qualification/index','MemberQualification',0,1,1,1,0
FROM system_menu query_button JOIN system_menu member_page ON member_page.id=query_button.parent_id
WHERE query_button.permission='member:user:query' AND query_button.deleted=0 AND member_page.deleted=0
  AND NOT EXISTS (SELECT 1 FROM system_menu p WHERE p.component='member/cocoflash/qualification/index' AND p.deleted=0)
LIMIT 1;

INSERT INTO system_menu(name,permission,type,sort,parent_id,status,visible,keep_alive,always_show,deleted)
SELECT '进货资格查看','member:qualification:query',3,1,p.id,0,1,1,1,0
FROM system_menu p WHERE p.component='member/cocoflash/qualification/index' AND p.deleted=0
  AND NOT EXISTS (SELECT 1 FROM system_menu b WHERE b.permission='member:qualification:query' AND b.deleted=0)
LIMIT 1;

INSERT INTO system_menu(name,permission,type,sort,parent_id,status,visible,keep_alive,always_show,deleted)
SELECT '进货资格审核','member:qualification:review',3,2,p.id,0,1,1,1,0
FROM system_menu p WHERE p.component='member/cocoflash/qualification/index' AND p.deleted=0
  AND NOT EXISTS (SELECT 1 FROM system_menu b WHERE b.permission='member:qualification:review' AND b.deleted=0)
LIMIT 1;

-- Upgrade the first 006 revision without replacing permission IDs or role grants.
UPDATE system_menu b JOIN system_menu p ON p.component='member/cocoflash/qualification/index' AND p.deleted=0
SET b.parent_id=p.id
WHERE b.permission IN ('member:qualification:query','member:qualification:review') AND b.deleted=0
  AND b.parent_id<>p.id;

-- Existing qualification-authorized roles also need the new parent page in yshop's route tree.
INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT rm.role_id,p.id,rm.tenant_id
FROM system_role_menu rm JOIN system_menu b ON b.id=rm.menu_id AND b.deleted=0
JOIN system_menu p ON p.component='member/cocoflash/qualification/index' AND p.deleted=0
WHERE rm.deleted=0 AND b.permission IN ('member:qualification:query','member:qualification:review')
  AND NOT EXISTS (SELECT 1 FROM system_role_menu existing WHERE existing.role_id=rm.role_id
                  AND existing.menu_id=p.id AND existing.tenant_id=rm.tenant_id AND existing.deleted=0);
