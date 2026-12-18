#!/usr/bin/env python3
"""Run local catalog acceptance against explicitly supplied disposable services."""
import argparse
import concurrent.futures
import json
import re
import os
from pathlib import Path
import subprocess
import sys
import time
from urllib.parse import urlparse

ROOT = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser(description='Run disposable local acceptance checks')
parser.add_argument('--full-release', action='store_true', help='also run the independent local M07 desk, reconciliation and recovery checks')
parser.add_argument('--refund-quick', action='store_true', help='run isolated refund client and Java policy checks; no services')
parser.add_argument('--workers', type=int, default=16, help='quick total worker budget and native concurrency, 1 to 32')
args = parser.parse_args()
if not 1 <= args.workers <= 32:
    parser.error('workers must be between 1 and 32')
if args.refund_quick:
    if args.full_release:
        parser.error('--refund-quick cannot be combined with --full-release')
    print('Quick scope: client checks and pure Java decision selection; excludes database, HTTP and M07 release checks', flush=True)
    started = time.monotonic()
    print(f'Quick total worker budget: {args.workers}', flush=True)
    commands = [[sys.executable, str(ROOT / 'tests/native_client_verify.py'), '--refund-quick', '--workers', str(max(1, args.workers - 1))],
                [sys.executable, str(ROOT / 'tests/store_after_sales/run_policy.py')]]
    with concurrent.futures.ThreadPoolExecutor(max_workers=min(2, args.workers)) as pool:
        results = list(pool.map(subprocess.call, commands))
    print(f'Quick total wall time: {time.monotonic() - started:.3f}s', flush=True)
    raise SystemExit(1 if any(results) else 0)
started = time.monotonic()
required = ('JAVA_HOME', 'CATALOG_MAVEN', 'CATALOG_TEST_URL', 'CATALOG_TEST_USER', 'CATALOG_TEST_PASSWORD',
            'CATALOG_API_URL', 'CATALOG_API_USER', 'CATALOG_API_PASSWORD', 'CATALOG_OTHER_USER',
            'CATALOG_OTHER_PASSWORD', 'CATALOG_READ_USER', 'CATALOG_READ_PASSWORD', 'CATALOG_MEMBER_MOBILE',
            'CATALOG_MEMBER_PASSWORD', 'CATALOG_API_DATABASE', 'CATALOG_FIXTURE_CONTROL', 'BUYER_TEST_URL', 'BUYER_TEST_USER', 'BUYER_TEST_PASSWORD', 'BUYER_API_URL', 'BUYER_API_DATABASE', 'BUYER_API_PASSWORD', 'BUYER_MOBILE_1', 'BUYER_MOBILE_2', 'BUYER_MOBILE_3', 'QUOTE_MOBILE_1', 'QUOTE_MOBILE_2', 'QUOTE_MOBILE_3', 'ORDER_MOBILE_1', 'ORDER_MOBILE_2', 'ORDER_MOBILE_3', 'ORDER_FAULT_CONTROL', 'ORDER_MYSQL_BIN', 'ORDER_MYSQL_DEFAULTS', 'ORDER_MYSQL_PORT', 'PAYMENT_FAULT_CONTROL')
missing = [name for name in required if not os.environ.get(name)]
if missing:
    raise SystemExit('Missing isolated-test settings: ' + ', '.join(missing))
jdbc = os.environ['CATALOG_TEST_URL']
api = urlparse(os.environ['CATALOG_API_URL'])
if not jdbc.startswith('jdbc:mysql://127.0.0.1:') or api.scheme != 'http' or api.hostname != '127.0.0.1':
    raise SystemExit('Both database and API must use isolated loopback endpoints')
database = jdbc.split('/', 3)[-1].split('?', 1)[0]
buyer = os.environ['BUYER_TEST_URL']
if not buyer.startswith('jdbc:mysql://127.0.0.1:'):
    raise SystemExit('Buyer fixture must use an isolated loopback database')
buyer_database = buyer.split('/', 3)[-1].split('?', 1)[0]
if os.environ['BUYER_API_URL'].rstrip('/') != os.environ['CATALOG_API_URL'].rstrip('/') or os.environ['BUYER_API_DATABASE'] != os.environ['CATALOG_API_DATABASE']:
    raise SystemExit('Buyer HTTP tests must use the isolated catalog API database')
if not database or not buyer_database.startswith('buyer_') or len({database, buyer_database, os.environ['CATALOG_API_DATABASE']}) != 3:
    raise SystemExit('Product fixture, buyer fixture and API must use different disposable databases')
# The M07 scripts mutate their own disposable store. Validate every required
# input before starting any check, and never print private role-file contents.
m07_env = None
if args.full_release:
    names = ('M07_BASE', 'M07_DATABASE', 'M07_MYSQL_BIN', 'M07_MYSQL_CNF', 'M07_MYSQL_PORT',
             'M07_ROLES_FILE', 'M07_OTHER_ROLES_FILE', 'M07_BUYERS_FILE', 'M07_PAYMENT_FAULT')
    missing_m07 = [name for name in names if not os.environ.get(name)]
    if missing_m07:
        raise SystemExit('Missing full-release M07 settings: ' + ', '.join(missing_m07))
    base = urlparse(os.environ['M07_BASE'])
    try:
        m07_port = base.port
        ordinary_port = api.port
    except ValueError:
        raise SystemExit('M07_BASE must be a dedicated loopback HTTP origin') from None
    if (base.scheme != 'http' or base.hostname != '127.0.0.1' or m07_port is None or
        base.username is not None or base.password is not None or base.path not in ('', '/') or base.query or base.fragment):
        raise SystemExit('M07_BASE must be a dedicated loopback HTTP origin')
    if (base.hostname, m07_port) == (api.hostname, ordinary_port):
        raise SystemExit('M07 API must differ from the ordinary API')
    m07_db = os.environ['M07_DATABASE']
    if not re.fullmatch(r'cocoflash_upgrade_\d{8}_\d{6}', m07_db):
        raise SystemExit('M07_DATABASE must name a dedicated synthetic fixture')
    if m07_db in {database, buyer_database, os.environ['CATALOG_API_DATABASE']}:
        raise SystemExit('M07 database must differ from every ordinary test database')
    try:
        port = int(os.environ['M07_MYSQL_PORT'])
        if not 1 <= port <= 65535:
            raise ValueError()
        if Path(os.environ['M07_PAYMENT_FAULT']).resolve() == Path(os.environ['PAYMENT_FAULT_CONTROL']).resolve():
            raise ValueError()
        for name in ('M07_MYSQL_BIN', 'M07_MYSQL_CNF', 'M07_BUYERS_FILE', 'M07_PAYMENT_FAULT'):
            if not Path(os.environ[name]).is_file():
                raise ValueError()
        roles = json.loads(Path(os.environ['M07_ROLES_FILE']).read_text())
        other_roles = json.loads(Path(os.environ['M07_OTHER_ROLES_FILE']).read_text())
        buyers = json.loads(Path(os.environ['M07_BUYERS_FILE']).read_text())['accounts']
        retail = [x for x in buyers if x.get('purpose') == 'retail']
        if len(retail) != 1 or not all(isinstance(retail[0].get(k), str) and retail[0][k] for k in ('mobile', 'password')):
            raise ValueError()
        def role(source, purpose):
            matches = [x for x in source if x.get('purpose') == purpose]
            if len(matches) != 1 or not all(isinstance(matches[0].get(k), str) and matches[0][k] for k in ('username', 'password')):
                raise ValueError()
            return matches[0]
        m07_env = os.environ.copy()
        m07_env['DESK_TEST_URL'] = os.environ['M07_BASE']
        for prefix, account in (('DESK_OPS', role(roles, 'order_ops')),
                                ('DESK_FINANCE', role(roles, 'finance_only')),
                                ('DESK_PRODUCT', role(other_roles, 'product_only'))):
            m07_env[prefix + '_USER'] = account['username']
            m07_env[prefix + '_PASSWORD'] = account['password']
    except (OSError, ValueError, TypeError, AttributeError, KeyError, json.JSONDecodeError):
        raise SystemExit('Invalid M07 local paths, role files, MySQL port or shared fault control') from None
print('Scope: ordinary Java/MySQL, HTTP/API and native checks' +
      (' plus isolated M07 release checks' if args.full_release else '; use --full-release for the separate M07 checks'))

commands = {
    'Java/MySQL': ([os.environ['CATALOG_MAVEN'], '-pl', 'yshop-module-mall/yshop-module-product-biz,yshop-module-infra/yshop-module-infra-biz,yshop-module-member/yshop-module-member-biz,yshop-module-mall/yshop-module-order-biz', '-am',
                    '-Dtest=CatalogMySqlTest,CatalogPublicationRulesTest,SyntheticCatalogSourceTest,FenDeserializerTest,CatalogSafetyConfigurationTest,CatalogLegacyWebBoundaryTest,SyntheticCatalogAssetPolicyTest,CatalogSqlCompatibilityTest,CatalogStaffSchemaTest,ProductMaterialServiceTest,CatalogSnapshotReaderTest,CatalogSyncMySqlTest,CatalogSyncRetryTest,CatalogCustomerChoiceMySqlTest,CatalogUnverifiedDimensionsMySqlTest,CatalogCategoryMySqlTest,JackyunTestReaderTest,JackyunSampleCatalogSourceTest,JackyunSampleCatalogMySqlTest,FileServiceImplTest,BuyerQualificationMySqlTest,BuyerQualificationPolicyTest,RetailRefundPolicyTest,CheckoutTermSnapshotTest',
                    '-Dsurefire.failIfNoSpecifiedTests=false', 'test', '-q'], ROOT / 'yshop-drink-boot3'),
    'HTTP/API': ([sys.executable, str(ROOT / 'tests/catalog_fresh_api_check.py')], ROOT),
    'Decision policy': ([sys.executable, str(ROOT / 'tests/store_after_sales/run_policy.py')], ROOT),
    'Native/client': ([sys.executable, str(ROOT / 'tests/native_client_verify.py'), '--workers', str(args.workers)], ROOT),
}

def run(item):
    name, (cmd, cwd) = item
    result = subprocess.run(cmd, cwd=cwd, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    if name == 'Native/client' and result.returncode == 0:
        dispatch = subprocess.run([sys.executable, str(ROOT / 'tests/release_checks_dispatch_test.py')], cwd=ROOT,
                                  text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        return name, dispatch.returncode, result.stdout + dispatch.stdout
    if name == 'HTTP/API' and result.returncode == 0:
        # The ordinary HTTP scenarios share the same disposable store in this order.
        output = result.stdout
        for script in (
            'catalog_api_check.py', 'catalog_sync_http_check.py', 'catalog_materials_api_check.py',
            'catalog_categories_http_check.py', 'store_public_http_check.py', 'buyer_qualification_http_check.py',
            'checkout_quote_api_check.py', 'order_lock_api_check.py', 'retail_lens_consent_api_check.py', 'local_payment_api_check.py',
            'shipment_readback_api_check.py', 'warehouse_trace_api_check.py',
            'ordinary_after_sale_api_check.py', 'return_receipt_correction_api_check.py', 'retail_auto_refund_api_check.py', 'retail_mixed_shipment_api_check.py', 'combined_refund_api_check.py',
        ):
            step = subprocess.run([sys.executable, str(ROOT / 'tests' / script)], cwd=ROOT, text=True,
                                  stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
            output += step.stdout
            if step.returncode:
                return name, step.returncode, output
        return name, 0, output
    return name, result.returncode, result.stdout

def run_m07():
    output = []
    for script in ('staff_transaction_desk_http_check.py', 'ledger_recovery_http_check.py',
                   'statement_correction_http_check.py'):
        step = subprocess.run([sys.executable, str(ROOT / 'tests' / script)], cwd=ROOT, env=m07_env,
                              text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        text = step.stdout[-12000:]
        for secret in (m07_env['DESK_OPS_PASSWORD'], m07_env['DESK_FINANCE_PASSWORD'], m07_env['DESK_PRODUCT_PASSWORD'], retail[0]['password']):
            text = text.replace(secret, '[redacted]')
        output.append(f'M07/{script}: {"PASS" if step.returncode == 0 else "FAIL"} (exit {step.returncode})\n{text}')
        if step.returncode:
            return 'M07', step.returncode, '\n'.join(output)
    return 'M07', 0, '\n'.join(output)

with concurrent.futures.ThreadPoolExecutor(max_workers=len(commands) + int(args.full_release)) as pool:
    futures = [pool.submit(run, item) for item in commands.items()]
    if args.full_release:
        futures.append(pool.submit(run_m07))
    results = [future.result() for future in futures]
failed = False
for name, code, output in results:
    print(f'{name}: {"PASS" if code == 0 else "FAIL"} (exit {code})')
    if output.strip():
        print(output[-12000:])
    failed |= code != 0
if args.full_release:
    print('M07 process-restart check is separate and must be run against the documented known application.')
print(f'Wall time: {time.monotonic() - started:.3f}s')
raise SystemExit(1 if failed else 0)
