-- Add the checkout settings page without granting permissions to new roles.
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show,deleted)
SELECT '结算设置','',2,40,config_page.parent_id,'checkout-rule','ep:setting',
       'mall/order/cocoflash/rule/index','CocoflashCheckoutRule',0,1,1,1,0
FROM system_menu b JOIN system_menu config_page ON config_page.id=b.parent_id
WHERE b.permission='infra:config:query' AND b.deleted=0 AND config_page.deleted=0
  AND NOT EXISTS (SELECT 1 FROM system_menu p WHERE p.component='mall/order/cocoflash/rule/index' AND p.deleted=0)
LIMIT 1;

INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT rm.role_id,p.id,rm.tenant_id
FROM system_role_menu rm JOIN system_menu b ON b.id=rm.menu_id AND b.deleted=0
JOIN system_menu p ON p.component='mall/order/cocoflash/rule/index' AND p.deleted=0
WHERE rm.deleted=0 AND b.permission='infra:config:query'
  AND NOT EXISTS (SELECT 1 FROM system_role_menu e WHERE e.role_id=rm.role_id AND e.menu_id=p.id AND e.tenant_id=rm.tenant_id AND e.deleted=0);

CREATE TABLE IF NOT EXISTS cocoflash_checkout_rule_audit (
  tenant_id BIGINT NOT NULL,
  version BIGINT NOT NULL,
  wholesale_minimum INT NOT NULL,
  freight_fen INT NOT NULL,
  actor_id BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (tenant_id,version)
) ENGINE=InnoDB;

INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show,deleted)
SELECT '待核实进货资格','',2,41,order_page.parent_id,'qualification-hold','ep:warning',
       'mall/order/cocoflash/hold/index','CocoflashQualificationHold',0,1,1,1,0
FROM system_menu b JOIN system_menu order_page ON order_page.id=b.parent_id
WHERE b.permission='order:store-order:query' AND b.deleted=0 AND order_page.deleted=0
  AND NOT EXISTS (SELECT 1 FROM system_menu p WHERE p.component='mall/order/cocoflash/hold/index' AND p.deleted=0)
LIMIT 1;
INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT rm.role_id,p.id,rm.tenant_id
FROM system_role_menu rm JOIN system_menu b ON b.id=rm.menu_id AND b.deleted=0
JOIN system_menu p ON p.component='mall/order/cocoflash/hold/index' AND p.deleted=0
JOIN system_role_menu rm2 ON rm2.role_id=rm.role_id AND rm2.tenant_id=rm.tenant_id AND rm2.deleted=0
JOIN system_menu b2 ON b2.id=rm2.menu_id AND b2.deleted=0 AND b2.permission='member:qualification:review'
WHERE rm.deleted=0 AND b.permission='order:store-order:query'
  AND NOT EXISTS (SELECT 1 FROM system_role_menu e WHERE e.role_id=rm.role_id AND e.menu_id=p.id AND e.tenant_id=rm.tenant_id AND e.deleted=0);
