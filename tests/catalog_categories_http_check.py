#!/usr/bin/env python3
"""Exercise configured single-shop categories through ordinary staff/customer APIs."""
import json
import os
from urllib.parse import quote
from urllib.request import Request, urlopen

base = os.environ['CATALOG_API_URL'].rstrip('/')
if not base.startswith('http://127.0.0.1:') or base == 'http://127.0.0.1:48582':
    raise SystemExit('An isolated local application is required')

def request(path, method='GET', data=None, token=None):
    headers = {'tenant-id': '1', 'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    payload = json.dumps(data).encode() if data is not None else None
    with urlopen(Request(base + path, payload, headers, method=method), timeout=15) as response:
        return json.load(response)

def ok(response):
    if response.get('code') != 0:
        raise AssertionError((response.get('code'), response.get('msg')))
    return response['data']

admin = ok(request('/admin-api/system/auth/login', 'POST', {
    'username': os.environ['CATALOG_API_USER'], 'password': os.environ['CATALOG_API_PASSWORD']
}))['accessToken']
prefix = '/admin-api/product/cocoflash/'
sync = ok(request(prefix + 'sync', 'POST', {}, admin))
assert sync['products'] == 6 and sync['skus'] == 12
items = ok(request(prefix + 'categories', token=admin))
assert len(items) == 3
assert all(item['name'] not in ('饮料', '主食', '甜点') for item in items)
day = next(item for item in items if item['name'] == '日抛')
assert {'diameter', 'color', 'power', 'period'}.issubset(day['filters'])
rename = {'id': day['id'], 'version': day['version'], 'name': '测试日抛', 'sort': 3, 'filters': ['diameter', 'color']}
changed = ok(request(prefix + 'categories', 'PUT', rename, admin))
assert changed['id'] == day['id'] and changed['version'] == day['version'] + 1
assert request(prefix + 'categories', 'PUT', rename, admin)['code'] == 409
invalid = dict(rename, version=changed['version'], filters=['other-shop-only'])
assert request(prefix + 'categories', 'PUT', invalid, admin)['code'] != 0
other = ok(request(prefix + 'categories', 'POST', {'name': '新增测试分类'}, admin))
page = ok(request(prefix + 'page?pageNo=1&pageSize=100', token=admin))
product = next(item for item in page['list'] if item['sourceCode'] == 'TEST-A')
assert product['category'] == '测试日抛'
original = {sku['id']: sku['prices'] for sku in product['skus']}
body = {key: product[key] for key in ('id', 'version', 'displayName', 'description', 'image', 'category', 'sort', 'registration')}
body['categoryId'] = other['id']
body['prices'] = [dict(skuId=sku['id'], **sku['prices']) for sku in product['skus']]
saved = ok(request(prefix + 'presentation', 'PUT', body, admin))
assert saved['category'] == '新增测试分类'
assert {sku['id']: sku['prices'] for sku in saved['skus']} == original
unknown = dict(body, version=saved['version'], categoryId=1)
assert request(prefix + 'presentation', 'PUT', unknown, admin)['code'] != 0
public = ok(request('/app-api/product/cocoflash/categories'))
assert [c['id'] for c in public] == [c['id'] for c in ok(request(prefix + 'categories', token=admin))]
assert all('availableFilters' not in c for c in public)
# A mapped yshop category is read-only in the old category menu. Its reason
# names the ordinary staff page that owns versioned edits.
legacy_path = '/admin-api/product/category/'
legacy = ok(request(legacy_path + 'get?id=' + str(day['id']), token=admin))
legacy_payload = dict(legacy, picUrl=legacy.get('picUrl') or 'https://example.invalid/category.png')
legacy_edit = dict(legacy_payload, name='旧菜单更名', sort=88, status=0)
for edit in (legacy_edit, dict(legacy_payload, status=1)):
    rejected = request(legacy_path + 'update', 'PUT', edit, admin)
    assert rejected['code'] == 409 and '分类与筛选' in rejected['msg'], rejected
rejected = request(legacy_path + 'delete?id=' + str(day['id']), 'DELETE', token=admin)
assert rejected['code'] == 409 and '分类与筛选' in rejected['msg'], rejected
assert ok(request(legacy_path + 'get?id=' + str(day['id']), token=admin)) == legacy
assert next(c for c in ok(request(prefix + 'categories', token=admin)) if c['id'] == day['id']) == changed
assert ok(request(prefix + 'detail?id=' + str(product['id']), token=admin))['categoryId'] == other['id']
# Original restaurant category remains editable through the original route.
original_category = ok(request(legacy_path + 'get?id=1', token=admin))
edited_category = dict(original_category, name='原分类测试更名')
ok(request(legacy_path + 'update', 'PUT', edited_category, admin))
assert ok(request(legacy_path + 'get?id=1', token=admin))['name'] == '原分类测试更名'
ok(request(legacy_path + 'update', 'PUT', original_category, admin))
assert ok(request(legacy_path + 'get?id=1', token=admin))['name'] == original_category['name']

assert request(prefix + 'categories')['code'] != 0
reader = ok(request('/admin-api/system/auth/login', 'POST', {
    'username': os.environ['CATALOG_READ_USER'], 'password': os.environ['CATALOG_READ_PASSWORD']
}))['accessToken']
assert len(ok(request(prefix + 'categories', token=reader))) >= 3
assert request(prefix + 'categories', 'PUT', dict(rename, version=changed['version']), reader)['code'] != 0
assert request(prefix + 'categories', 'POST', {'name': '只读不可新增'}, reader)['code'] != 0
print('Sample category', day['id'], 'selected from', len(items), 'mall-owned categories')
print('Sync/bootstrap, scoped listing, rename, stale update, unknown key, assignment, foreign ID and guest projection passed')
