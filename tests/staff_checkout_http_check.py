"""Exercise checkout administration against a disposable, migrated local fixture.

Requires STAFF_CHECKOUT_URL, STAFF_CHECKOUT_USER, STAFF_CHECKOUT_PASSWORD and
STAFF_CHECKOUT_DENIED_USER/PASSWORD. This test changes the isolated rule.
"""
import json
import os
from urllib.error import HTTPError
from urllib.request import Request, urlopen

base = os.environ['STAFF_CHECKOUT_URL'].rstrip('/')
assert base.startswith('http://127.0.0.1:'), 'Only isolated loopback fixtures are permitted'

def call(path, method='GET', data=None, token=None, tenant=None):
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    if tenant is not None:
        headers['tenant-id'] = str(tenant)
    req = Request(base + '/admin-api' + path, data=None if data is None else json.dumps(data).encode(), headers=headers, method=method)
    try:
        with urlopen(req, timeout=15) as response:
            return json.load(response)
    except HTTPError as error:
        try:
            return json.load(error)
        except ValueError:
            return {'code': error.code}

def login(user, password):
    result = call('/system/auth/login', 'POST', {'username': user, 'password': password})
    assert result['code'] == 0, 'staff login failed'
    return result['data']['accessToken']

def check(result, name):
    assert result['code'] == 0, f'{name}: {result}'
    return result['data']

admin = login(os.environ['STAFF_CHECKOUT_USER'], os.environ['STAFF_CHECKOUT_PASSWORD'])
denied = login(os.environ['STAFF_CHECKOUT_DENIED_USER'], os.environ['STAFF_CHECKOUT_DENIED_PASSWORD'])
path = '/order/cocoflash/rule'
old = check(call(path, token=admin), 'rule read')
version = old['version'] if old else 0
saved = check(call(path, 'PUT', {'version': version, 'wholesaleMinimum': 12, 'freightFen': 801}, admin), 'rule save')
assert saved['version'] == version + 1 and saved['freightFen'] == 801 and saved['updatedBy'], 'rule or audit metadata incorrect'
assert call(path, 'PUT', {'version': version, 'wholesaleMinimum': 13, 'freightFen': 1}, admin)['code'] != 0, 'stale version accepted'
assert check(call(path, token=admin), 'rule reread')['freightFen'] == 801, 'stale request changed the rule'
assert call(path, token=admin, tenant=999999)['code'] != 0, 'mismatched tenant read accepted'
assert call(path, 'PUT', {'version': saved['version'], 'wholesaleMinimum': 5, 'freightFen': 0}, denied)['code'] != 0, 'unprivileged rule write accepted'
hold = '/order/cocoflash/payment/qualification-review'
page = check(call(hold + '/page?pageNo=1&pageSize=20', token=admin), 'hold page')
assert isinstance(page['list'], list) and page['total'] >= len(page['list']), 'invalid page'
assert call(hold + '/page?pageNo=1&pageSize=20', token=denied)['code'] != 0, 'unprivileged hold read accepted'
assert call(hold + '/page?pageNo=1&pageSize=20', token=admin, tenant=999999)['code'] != 0, 'mismatched tenant hold read accepted'
assert call(hold, 'POST', {'orderNo': 'missing', 'decision': 'ALLOW', 'reason': ''}, admin)['code'] != 0, 'blank decision reason accepted'
print('Staff checkout HTTP checks passed; fixture rule intentionally changed.')
