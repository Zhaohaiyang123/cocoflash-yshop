#!/usr/bin/env python3
"""Replay 008 over separate restored synthetic legacy-order fixtures."""
from pathlib import Path
import hashlib
import os
import subprocess

names=[os.environ['ORDER_UPGRADE_DB'],os.environ['ORDER_UPGRADE_BAD_DB']]
if len(set(names))!=2 or any(not name.startswith('buyer_order_upgrade_') for name in names):
    raise SystemExit('Two separate dedicated synthetic upgrade fixtures are required')
if not os.environ['ORDER_MYSQL_PORT'].isdigit() or not 1024 <= int(os.environ['ORDER_MYSQL_PORT']) <= 65535:
    raise SystemExit('Upgrade fixture requires an explicit local test MySQL port')
base=[os.environ['ORDER_MYSQL_BIN'],'--defaults-file='+os.environ['ORDER_MYSQL_DEFAULTS'],
      '--no-login-paths','--protocol=TCP','--host=127.0.0.1','--port='+os.environ['ORDER_MYSQL_PORT'],
      '--batch','--skip-column-names']
migration=(Path(__file__).resolve().parents[1]/'yshop-drink-boot3/sql/cocoflash/008_order_lock.sql').read_bytes()
def run(database,sql):
    result=subprocess.run(base+[database],input=sql.encode() if isinstance(sql,str) else sql,capture_output=True)
    if result.returncode:raise AssertionError('Dedicated migration operation failed')
    return result.stdout.strip()
def checksum(database,sql):return hashlib.sha256(run(database,sql)).hexdigest()
queries={'orders':'SELECT order_no,tenant_id,member_id,quote_id,snapshot_json,state,reason,shortages_json,cancel_requested,send_started,payment_deadline,created_at,updated_at FROM cocoflash_purchase_order ORDER BY order_no',
         'sales':'SELECT order_no,state,created_at,locked_at FROM cocoflash_mock_sale ORDER BY order_no',
         'lines':'SELECT order_no,sku_id,erp_instance,erp_sku_id,requested_boxes,locked_boxes,released_boxes FROM cocoflash_mock_sale_line ORDER BY order_no,sku_id',
         'stock':'SELECT erp_instance,erp_sku_id,available_boxes FROM cocoflash_mock_inventory ORDER BY erp_instance,erp_sku_id'}
good,bad=names
sample=run(good,'SELECT order_no,state FROM cocoflash_purchase_order').decode().split('\t')
assert len(sample)==2 and sample[1]=='WAIT_PAY' and len(sample[0])==32
before={name:checksum(good,sql) for name,sql in queries.items()}
for _ in range(2):
    run(good,migration)
    assert {name:checksum(good,sql) for name,sql in queries.items()}==before
    assert run(good,"SELECT COUNT(*) FROM cocoflash_purchase_order_line p JOIN cocoflash_mock_sale_line l ON p.order_no=l.order_no AND p.sku_id=l.sku_id AND p.line_id=l.order_line_id WHERE l.unit_fen IS NOT NULL")==b'1'
# The old supplier SKU conflicts with the frozen line. Do not manufacture a match.
stock_before=checksum(bad,queries['stock'])
run(bad,"UPDATE cocoflash_mock_sale_line SET erp_sku_id='UNMATCHED-SAMPLE'")
for _ in range(2):
    run(bad,migration)
    assert run(bad,"SELECT state,review_previous_state FROM cocoflash_purchase_order")==b'HISTORIC_REVIEW\tWAIT_PAY'
    assert run(bad,'SELECT order_line_id IS NULL,unit_fen IS NULL,locked_boxes,released_boxes FROM cocoflash_mock_sale_line')==b'1\t1\t2\t0'
    assert checksum(bad,queries['stock'])==stock_before
print('Order migration: two replays preserved original fields; conflicting line stayed unverified and held')
