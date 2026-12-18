#!/usr/bin/env python3
"""Check release orchestration without starting a database or a server."""
import contextlib
import io
import json
import os
from pathlib import Path
import runpy
import sys
import tempfile
import threading
import unittest
from unittest.mock import patch
from types import SimpleNamespace

SCRIPT = Path(__file__).resolve().parents[1] / 'tools/core_verify_tool.py'

class ReleaseDispatchTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root = Path(self.tmp.name)
        def file(name, content='fixture'):
            path = root / name
            path.write_text(content)
            return str(path)
        self.env = {name: 'fixture' for name in (
            'JAVA_HOME CATALOG_MAVEN CATALOG_TEST_USER CATALOG_TEST_PASSWORD CATALOG_API_USER CATALOG_API_PASSWORD '
            'CATALOG_OTHER_USER CATALOG_OTHER_PASSWORD CATALOG_READ_USER CATALOG_READ_PASSWORD CATALOG_MEMBER_MOBILE '
            'CATALOG_MEMBER_PASSWORD CATALOG_FIXTURE_CONTROL BUYER_TEST_USER BUYER_TEST_PASSWORD BUYER_API_PASSWORD '
            'BUYER_MOBILE_1 BUYER_MOBILE_2 BUYER_MOBILE_3 QUOTE_MOBILE_1 QUOTE_MOBILE_2 QUOTE_MOBILE_3 '
            'ORDER_MOBILE_1 ORDER_MOBILE_2 ORDER_MOBILE_3 ORDER_FAULT_CONTROL ORDER_MYSQL_BIN ORDER_MYSQL_DEFAULTS '
            'ORDER_MYSQL_PORT').split()}
        self.env.update(CATALOG_TEST_URL='jdbc:mysql://127.0.0.1:3306/catalog',
                        BUYER_TEST_URL='jdbc:mysql://127.0.0.1:3306/buyer_test',
                        CATALOG_API_URL='http://127.0.0.1:4001', BUYER_API_URL='http://127.0.0.1:4001',
                        CATALOG_API_DATABASE='buyer_api', BUYER_API_DATABASE='buyer_api',
                        PAYMENT_FAULT_CONTROL=file('ordinary-fault'), M07_PAYMENT_FAULT=file('m07-fault'),
                        M07_BASE='http://127.0.0.1:4002', M07_DATABASE='cocoflash_upgrade_20261211_123456',
                        M07_MYSQL_BIN=file('mysql'), M07_MYSQL_CNF=file('mysql.cnf'), M07_MYSQL_PORT='3306',
                        M07_BUYERS_FILE=file('buyers.json', json.dumps({'accounts': [{'purpose': 'retail', 'mobile': 'fixture', 'password': 'private-buyer'}]})),
                        M07_ROLES_FILE=file('roles.json', json.dumps([
                            {'purpose': 'order_ops', 'username': 'op', 'password': 'private-op'},
                            {'purpose': 'finance_only', 'username': 'fin', 'password': 'private-fin'}])),
                        M07_OTHER_ROLES_FILE=file('other.json', json.dumps([
                            {'purpose': 'product_only', 'username': 'prod', 'password': 'private-prod'}])))

    def invoke(self, args, env=None, fail=None, overlap=False):
        calls = []
        ordinary_started = threading.Event()
        m07_started = threading.Event()
        def fake_run(cmd, **kwargs):
            calls.append((cmd, kwargs))
            if overlap and 'catalog_fresh_api_check.py' in str(cmd):
                ordinary_started.set()
                if not m07_started.wait(2):
                    return SimpleNamespace(returncode=9, stdout='M07 did not overlap ordinary')
            if overlap and 'staff_transaction_desk_http_check.py' in str(cmd):
                m07_started.set()
                if not ordinary_started.wait(2):
                    return SimpleNamespace(returncode=9, stdout='ordinary did not overlap M07')
            return SimpleNamespace(returncode=9 if fail and fail in str(cmd) else 0, stdout='injected failure' if fail and fail in str(cmd) else '')
        out = io.StringIO()
        with patch.dict(os.environ, env or self.env, clear=True), patch.object(sys, 'argv', [str(SCRIPT), *args]), \
                patch('subprocess.run', side_effect=fake_run), contextlib.redirect_stdout(out):
            with self.assertRaises(SystemExit) as done:
                runpy.run_path(str(SCRIPT), run_name='__main__')
        return done.exception.code, calls, out.getvalue()

    def test_full_dispatches_all_existing_m07_checks_in_order(self):
        code, calls, output = self.invoke(['--full-release'])
        self.assertEqual(code, 0)
        m07 = [(cmd, kw) for cmd, kw in calls if any(Path(str(x)).name in {
            'ledger_recovery_http_check.py', 'statement_correction_http_check.py',
            'staff_transaction_desk_http_check.py'} for x in cmd)]
        self.assertEqual([Path(cmd[-1]).name for cmd, _ in m07], [
            'staff_transaction_desk_http_check.py', 'ledger_recovery_http_check.py', 'statement_correction_http_check.py'])
        self.assertEqual(m07[0][1]['env']['DESK_OPS_USER'], 'op')
        self.assertNotIn('private-op', output)
        self.assertIn('process-restart check is separate', output)

    def test_missing_and_shared_database_fail_before_any_dispatch(self):
        for invalid in ('missing', 'shared', 'same_api', 'shared_fault', 'bad_origin'):
            env = self.env.copy()
            if invalid == 'missing': del env['M07_DATABASE']
            if invalid == 'shared': env['CATALOG_API_DATABASE'] = env['BUYER_API_DATABASE'] = env['M07_DATABASE']
            if invalid == 'same_api': env['M07_BASE'] = env['CATALOG_API_URL']
            if invalid == 'shared_fault': env['M07_PAYMENT_FAULT'] = env['PAYMENT_FAULT_CONTROL']
            if invalid == 'bad_origin': env['M07_BASE'] = 'http://example.invalid:4002'
            code, calls, _ = self.invoke(['--full-release'], env)
            self.assertIsInstance(code, str, invalid)
            self.assertEqual(calls, [], invalid)

    def test_reactor_preserves_all_test_groups_and_failure(self):
        code, calls, output = self.invoke([], fail='CatalogMySqlTest')
        self.assertEqual(code, 1)
        maven = [cmd for cmd, _ in calls if cmd[0] == 'fixture']
        self.assertEqual(len(maven), 1)
        for test in ('CatalogMySqlTest', 'FileServiceImplTest', 'BuyerQualificationMySqlTest', 'RetailRefundPolicyTest', 'CheckoutTermSnapshotTest'):
            self.assertIn(test, str(maven[0]))
        self.assertIn('Java/MySQL: FAIL', output)

    def test_m07_failure_is_not_masked(self):
        code, calls, output = self.invoke(['--full-release'], fail='ledger_recovery_http_check.py')
        self.assertEqual(code, 1)
        self.assertIn('M07/ledger_recovery_http_check.py: FAIL', output)
        self.assertFalse(any('statement_correction_http_check.py' in str(cmd) for cmd, _ in calls))

    def test_m07_and_ordinary_dispatch_overlap(self):
        code, _, output = self.invoke(['--full-release'], overlap=True)
        self.assertEqual(code, 0, output)

    def test_default_never_dispatches_m07(self):
        code, calls, output = self.invoke([])
        self.assertEqual(code, 0)
        self.assertFalse(any('ledger_recovery_http_check.py' in str(cmd) for cmd, _ in calls))
        self.assertIn('--full-release', output)

if __name__ == '__main__':
    unittest.main()
