-- Serialize account resolution per configured shop and preserve one verified owner.
CREATE TABLE IF NOT EXISTS cocoflash_wx_account_lock (
  tenant_id BIGINT NOT NULL PRIMARY KEY
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_wx_account (
  tenant_id BIGINT NOT NULL,
  openid VARBINARY(100) NOT NULL,
  member_id BIGINT NOT NULL,
  PRIMARY KEY (tenant_id, openid),
  UNIQUE KEY uq_wx_member (tenant_id, member_id)
) ENGINE=InnoDB;
