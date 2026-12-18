-- Independent routes retain the existing backend permission boundaries.
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show,deleted)
SELECT '交易查询','',2,42,p.parent_id,'transaction-desk','ep:search','mall/order/cocoflash/desk/index','CocoflashTransactionDesk',0,1,1,1,0
FROM system_menu b JOIN system_menu p ON p.id=b.parent_id AND p.deleted=0
WHERE b.permission='order:store-order:query' AND b.deleted=0 AND NOT EXISTS (SELECT 1 FROM system_menu x WHERE x.component='mall/order/cocoflash/desk/index' AND x.deleted=0) LIMIT 1;
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show,deleted)
SELECT '商户账单与差异','',2,43,p.parent_id,'finance-desk','ep:money','mall/order/cocoflash/finance/index','CocoflashFinanceDesk',0,1,1,1,0
FROM system_menu b JOIN system_menu p ON p.id=b.parent_id AND p.deleted=0
WHERE b.permission='order:store-order:query' AND b.deleted=0 AND NOT EXISTS (SELECT 1 FROM system_menu x WHERE x.component='mall/order/cocoflash/finance/index' AND x.deleted=0) LIMIT 1;
INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT rm.role_id,p.id,rm.tenant_id FROM system_role_menu rm JOIN system_menu b ON b.id=rm.menu_id AND b.deleted=0
JOIN system_menu p ON p.component='mall/order/cocoflash/desk/index' AND p.deleted=0
WHERE rm.deleted=0 AND b.permission='order:store-order:query' AND NOT EXISTS (SELECT 1 FROM system_role_menu x WHERE x.role_id=rm.role_id AND x.menu_id=p.id AND x.tenant_id=rm.tenant_id AND x.deleted=0);
INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT rm.role_id,p.id,rm.tenant_id FROM system_role_menu rm JOIN system_menu b ON b.id=rm.menu_id AND b.deleted=0
JOIN system_menu p ON p.component='mall/order/cocoflash/finance/index' AND p.deleted=0
WHERE rm.deleted=0 AND b.permission='cocoflash:ledger:finance' AND NOT EXISTS (SELECT 1 FROM system_role_menu x WHERE x.role_id=rm.role_id AND x.menu_id=p.id AND x.tenant_id=rm.tenant_id AND x.deleted=0);
-- Make the existing directory ancestors visible to roles already entitled to each page.
INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT rm.role_id,parent.id,rm.tenant_id FROM system_role_menu rm JOIN system_menu page ON page.id=rm.menu_id AND page.deleted=0 JOIN system_menu parent ON parent.id=page.parent_id AND parent.deleted=0
WHERE rm.deleted=0 AND page.component IN ('mall/order/cocoflash/desk/index','mall/order/cocoflash/finance/index') AND NOT EXISTS (SELECT 1 FROM system_role_menu x WHERE x.role_id=rm.role_id AND x.menu_id=parent.id AND x.tenant_id=rm.tenant_id AND x.deleted=0);
INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT rm.role_id,grandparent.id,rm.tenant_id FROM system_role_menu rm JOIN system_menu page ON page.id=rm.menu_id AND page.deleted=0 JOIN system_menu parent ON parent.id=page.parent_id AND parent.deleted=0 JOIN system_menu grandparent ON grandparent.id=parent.parent_id AND grandparent.deleted=0
WHERE rm.deleted=0 AND page.component IN ('mall/order/cocoflash/desk/index','mall/order/cocoflash/finance/index') AND NOT EXISTS (SELECT 1 FROM system_role_menu x WHERE x.role_id=rm.role_id AND x.menu_id=grandparent.id AND x.tenant_id=rm.tenant_id AND x.deleted=0);
