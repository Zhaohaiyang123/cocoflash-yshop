#!/usr/bin/env python3
"""Exercise a separately configured synthetic fault source through staff HTTP."""
import os
from pathlib import Path
from catalog_api_check import ok, request

control = Path(os.environ['CATALOG_FIXTURE_CONTROL']).resolve()
if control.name != 'fixture-control.txt' or not control.is_file():
    raise SystemExit('Fixture control must be the local test marker file')
token = ok(request('/admin-api/system/auth/login', 'POST',
                   {'username': os.environ['CATALOG_API_USER'], 'password': os.environ['CATALOG_API_PASSWORD']}))['accessToken']
page_path = '/admin-api/product/cocoflash/page?pageNo=1&pageSize=100'
status_path = '/admin-api/product/cocoflash/sync-status'
before = ok(request(page_path, token=token))
old_status = ok(request(status_path, token=token))
assert old_status['lastSuccess']['state'] == 'SUCCESS'
assert old_status['source'] == 'local-synthetic' and old_status['scope'] == 'local-all'
try:
    control.write_text('FAIL_SECOND_PAGE')
    failure = request('/admin-api/product/cocoflash/sync', 'POST', {}, token)
    assert failure.get('code') != 0 and '第 2 页读取失败' in failure.get('msg', ''), failure
    failed_status = ok(request(status_path, token=token))
    assert failed_status['lastAttempt']['state'] == 'FAILED'
    assert failed_status['lastAttempt']['reason'] == '第 2 页读取失败'
    assert set(failed_status['lastAttempt']['affected']) == {'TEST-A', 'TEST-B', 'TEST-C'}
    assert failed_status['lastSuccess']['id'] == old_status['lastSuccess']['id']
    assert ok(request(page_path, token=token)) == before
finally:
    control.write_text('OK')
result = ok(request('/admin-api/product/cocoflash/sync', 'POST', {}, token))
assert result['products'] == 6 and result['skus'] == 12
recovered = ok(request(status_path, token=token))
assert recovered['lastAttempt']['state'] == 'SUCCESS'
assert recovered['lastSuccess']['id'] == recovered['lastAttempt']['id']
assert recovered['lastSuccess']['id'] > failed_status['lastAttempt']['id']
assert {'TEST-A03', 'TEST-D01'}.issubset(recovered['lastSuccess']['affected'])
assert request(status_path).get('code') != 0
print('Paged sync HTTP: 2-page failure preserved products, persisted reason, recovery and permissions passed')
