"""Check desk role isolation and validation against a disposable loopback server."""
import json
import os
from urllib.request import Request, urlopen
from urllib.error import HTTPError

base = os.environ['DESK_TEST_URL'].rstrip('/')
assert base.startswith('http://127.0.0.1:'), 'Use an isolated loopback server'

def call(path, method='GET', data=None, token=None):
    headers = {'Content-Type': 'application/json'}
    if token: headers['Authorization'] = 'Bearer ' + token
    request = Request(base + '/admin-api' + path, data=None if data is None else json.dumps(data).encode(), method=method, headers=headers)
    try:
        with urlopen(request, timeout=30) as response: return json.load(response)
    except HTTPError as error:
        try: return json.load(error)
        except ValueError: return {'code': error.code}

def login(prefix):
    response = call('/system/auth/login', 'POST', {'username': os.environ[prefix + '_USER'], 'password': os.environ[prefix + '_PASSWORD']})
    assert response['code'] == 0, prefix + ' login failed'
    return response['data']['accessToken']

ops, finance, product = (login(x) for x in ('DESK_OPS', 'DESK_FINANCE', 'DESK_PRODUCT'))
root = '/order/cocoflash/desk'
assert call(root + '/orders?page=1&pageSize=20', token=ops)['code'] == 0, 'operator cannot read orders'
assert call(root + '/orders?page=1&pageSize=20', token=finance)['code'] != 0, 'finance-only read orders'
assert call(root + '/orders?page=1&pageSize=20', token=product)['code'] != 0, 'product-only read orders'
assert call(root + '/finance/statement?from=2026-12-01&to=2026-12-02', token=finance)['code'] == 0, 'finance-only cannot read statement'
assert call(root + '/finance/statement?from=2026-12-01&to=2026-12-02', token=product)['code'] != 0, 'product-only read statement'
assert call(root + '/finance/statement?from=2026-01-01&to=2026-03-01', token=finance)['code'] != 0, 'unbounded date range accepted'
assert call(root + '/search?kind=UNKNOWN&value=123', token=ops)['code'] != 0, 'invalid identifier type accepted'
assert call(root + '/retry', 'POST', {'orderNo': 'missing', 'reason': ''}, ops)['code'] != 0, 'empty reason retry accepted'
print('Staff desk role and validation checks passed on isolated loopback fixture.')
