#!/usr/bin/env python3
"""Run existing native-client checks independently and name every failure."""
from concurrent.futures import ThreadPoolExecutor
import argparse
import hashlib
import time
from pathlib import Path
import shutil
import subprocess
import sys

root = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser()
parser.add_argument('--refund-quick', action='store_true')
parser.add_argument('--workers', type=int, default=16)
options = parser.parse_args()
if not 1 <= options.workers <= 32:
    parser.error('workers must be between 1 and 32')
started = time.monotonic()
node = shutil.which('node')
if not node:
    raise SystemExit('Native/client: node is required on PATH')
checks = [
    ['tests/native_guest_transfer.mjs'],
    ['tests/native_mall_review.mjs'],
    ['tests/mall_experience_boundaries.mjs'],
    ['tests/native_phone_corpus.mjs'],
    ['tests/native_shop_correction.mjs'],
    ['tests/native_session_scope.mjs'],
    ['tests/native_order_center_list.mjs'],
    ['tests/native_store_policy.mjs'],
    ['tests/native_wechat_login.mjs'],
    ['--test', 'yshop-drink-uniapp-vue3/tests/catalog-logic.test.mjs'],
    ['tests/native_entry_check.mjs'],
    ['tests/native_address_workflow.mjs'],
    ['tests/native_cart_logic.mjs'],
    ['tests/native_cart_store.mjs'],
    ['tests/native_checkout_workflow.mjs'],
    ['tests/buyer_client_check.mjs'],
    ['tests/buyer_documents_workflow.mjs'],
    ['tests/buyer_documents_owner.mjs'],
    ['tests/buyer_documents_independent.mjs'],
    ['tests/native_orders_logic.mjs'],
    ['tests/native_order_workflow.mjs'],
    ['tests/native_after_sale_workflow.mjs'],
    ['tests/native_after_sale_recovery.mjs'],
    ['tests/native_after_sale_review.mjs'],
    ['tests/native_after_sale_parcels.mjs'],
    ['tests/native_after_sale_callbacks.mjs'],
    ['tests/store_after_sales/desk_guard.mjs'],
    ['tests/store_after_sales/desk_component_smoke.mjs'],
    ['tests/store_after_sales/terms_component.mjs'],
    ['tests/native_lens_notice_workflow.mjs'],
    ['tests/store_public_mount_check.mjs'],
]
checks.append(['tests/store_after_sales/desk_decision.mjs'])
if options.refund_quick:
    checks = [check for check in checks if 'native_after_sale_' in check[-1] or 'store_after_sales/' in check[-1]]
print('Scope:', 'isolated staff and guest refund client checks' if options.refund_quick else 'all native client checks', flush=True)
print('Manifest:')
for check in checks:
    path = check[-1]
    print(f'{path} sha256={hashlib.sha256((root / path).read_bytes()).hexdigest()}')
print(f'Workers: {options.workers}')
def run(args):
    cmd = [node, *args]
    result = subprocess.run(cmd, cwd=root, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    return args[-1], result.returncode, result.stdout
with ThreadPoolExecutor(max_workers=options.workers) as pool:
    results = list(pool.map(run, checks))
failed = False
for path, code, output in results:
    print(f'{path}: {"PASS" if code == 0 else "FAIL"} (exit {code})')
    if code:
        failed = True
        args = next(check for check in checks if check[-1] == path)
        print('Command:', ' '.join([node, *args]))
        print(output[-8000:])
        if path == 'tests/store_after_sales/desk_component_smoke.mjs' and "Cannot find module 'typescript'" in output:
            print('Install the staff project dependencies locally, or set NODE_PATH to yshop-drink-vue3/node_modules containing typescript.')
print(f'Wall time: {time.monotonic() - started:.3f}s')
raise SystemExit(1 if failed else 0)
