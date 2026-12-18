#!/usr/bin/env python3
"""Verify 003 on a caller-provided empty, disposable MySQL 8 database."""
import argparse
from pathlib import Path
import subprocess

root = Path(__file__).resolve().parents[2]
parser = argparse.ArgumentParser()
parser.add_argument('--mysql', required=True)
parser.add_argument('--defaults-file', required=True)
parser.add_argument('--socket', required=True)
parser.add_argument('--database', required=True)
args = parser.parse_args()
if not args.database.startswith('paged_upgrade_') or not args.database[14:].isalnum():
    raise SystemExit('Use a new disposable database named paged_upgrade_<letters or numbers>')
cmd = [args.mysql, '--defaults-file=' + args.defaults_file, '--no-login-paths', '--protocol=SOCKET',
       '--socket=' + args.socket, '--batch', '--skip-column-names', args.database]
def sql(data):
    return subprocess.check_output(cmd, input=data.encode(), stderr=subprocess.PIPE).decode().strip()
assert sql("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()") == '0'
for filename in ['yshop-drink-boot3/sql/yixiang-drink-open.sql',
                 'yshop-drink-boot3/sql/cocoflash/001_erp_sku_identity.sql',
                 'yshop-drink-boot3/sql/cocoflash/002_catalog.sql']:
    sql((root / filename).read_text())
sql("""
INSERT INTO yshop_store_product (id,tenant_id,image,slider_image,store_name,store_info,keyword,cate_id,is_show,deleted)
VALUES (90000001,1,'','','legacy','','','',0,0);
INSERT INTO yshop_store_product_attr_value (id,product_id,sku,stock,price,cost,`unique`)
VALUES (90000002,90000001,'TEST-C01',0,0,0,'sync-upgrade-example');
INSERT INTO cocoflash_erp_sku_identity (sku_id,erp_instance,erp_sku_id)
VALUES (90000002,'local-synthetic','TEST-C01');
INSERT INTO cocoflash_catalog_product
(product_id,tenant_id,source_code,version,ever_published,display_name,description,image,category,sort,registration_required,dimensions,synced_at)
VALUES (90000001,1,'TEST-C',9,1,'Saved name','','','saved category',4,0,'[{"key":"package","name":"包装","unit":""}]',NOW(3));
INSERT INTO cocoflash_catalog_sku (sku_id,product_id,barcode,values_json,available_boxes,active,published,retail_fen,store_fen,wholesale_fen,issues)
VALUES (90000002,90000001,'','{"package":"单个装"}',5,1,1,1234,1000,800,'[]');
""")
check = """SELECT p.product_id,s.sku_id,p.version,p.display_name,p.category,s.published,
s.retail_fen,s.store_fen,s.wholesale_fen,s.available_boxes,CONVERT(i.erp_sku_id USING utf8mb4)
FROM cocoflash_catalog_product p JOIN cocoflash_catalog_sku s ON s.product_id=p.product_id
JOIN cocoflash_erp_sku_identity i ON i.sku_id=s.sku_id WHERE p.product_id=90000001"""
before = sql(check)
assert before.startswith('90000001\t90000002\t9\tSaved name')
migration = (root / 'yshop-drink-boot3/sql/cocoflash/003_catalog_sync.sql').read_text()
sql("ALTER TABLE cocoflash_catalog_product ADD COLUMN source_instance varchar(128) NOT NULL DEFAULT 'local-synthetic'")
wrong = subprocess.run(cmd, input=migration.encode(), stdout=subprocess.PIPE, stderr=subprocess.PIPE)
assert wrong.returncode != 0 and b'Catalog sync schema does not match migration 003' in wrong.stderr
assert sql(check) == before
sql("ALTER TABLE cocoflash_catalog_product MODIFY COLUMN source_instance varbinary(128) NOT NULL DEFAULT 'unexpected'")
wrong_default = subprocess.run(cmd, input=migration.encode(), stdout=subprocess.PIPE, stderr=subprocess.PIPE)
assert wrong_default.returncode != 0 and b'Catalog sync schema does not match migration 003' in wrong_default.stderr
assert sql(check) == before
sql("ALTER TABLE cocoflash_catalog_product MODIFY COLUMN source_instance varbinary(128) NOT NULL DEFAULT 'local-synthetic'")
sql(migration)
assert sql(check) == before
assert sql("SELECT CONVERT(source_display_code USING utf8mb4) FROM cocoflash_catalog_product WHERE product_id=90000001") == 'TEST-C'
assert sql("SELECT source_display_code FROM cocoflash_catalog_sku WHERE sku_id=90000002") == 'TEST-C01'
assert sql("SELECT CONVERT(erp_instance USING utf8mb4) FROM cocoflash_erp_sku_identity WHERE sku_id=90000002") == 'local-synthetic'
sql(migration)
assert sql(check) == before
print('Populated 002 upgrade: drift rejected, partial retry and replay preserved one product, one SKU, three prices, publication, stock and version')


# The later store-public migration must be safe to repeat on an existing
# upstream schema and must start with no exposed operating information.
store_sql = (root / 'yshop-drink-boot3/sql/cocoflash/020_store_public.sql').read_text()
for _ in range(2):
    sql(store_sql)
    assert sql(check) == before
    assert sql("SELECT COUNT(*) FROM cocoflash_store_public") == '0'
    assert sql("SELECT COUNT(*) FROM cocoflash_store_public_file") == '0'
    assert sql("SELECT COUNT(*) FROM cocoflash_store_public_history") == '0'
print('Store public MySQL upgrade: two passes preserve original rows and begin unpublished')
