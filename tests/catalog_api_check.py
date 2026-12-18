#!/usr/bin/env python3
"""Exercise a local, synthetic-only catalog instance supplied by the operator."""
import json
import os
import urllib.error
import urllib.parse
import urllib.request

BASE = os.environ['CATALOG_API_URL'].rstrip('/')
url = urllib.parse.urlparse(BASE)
if url.scheme != 'http' or url.hostname not in ('127.0.0.1', 'localhost'):
    raise SystemExit('Catalog test requires an isolated loopback HTTP endpoint')

def request(path, method='GET', data=None, token=None):
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    req = urllib.request.Request(BASE + path, data=None if data is None else json.dumps(data).encode(), method=method, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=30) as response:
            body = response.read()
            if response.headers.get_content_type() == 'image/jpeg':
                return body
            return json.loads(body)
    except urllib.error.HTTPError as exc:
        try:
            return json.loads(exc.read())
        except ValueError:
            return {'code': exc.code}

def ok(result):
    assert result.get('code') == 0, result
    return result.get('data')

def main():
    assert request('/admin-api/product/cocoflash/page').get('code') != 0
    assert request('/admin-api/product/cocoflash/page', token='test1').get('code') != 0
    assert request('/app-api/product/cocoflash/image/a.jpg').startswith(b'\xff\xd8')
    with urllib.request.urlopen(BASE + '/app-api/product/cocoflash/demo-document', timeout=30) as response:
        assert '不是产品注册证' in response.read().decode('utf-8')
    login = ok(request('/admin-api/system/auth/login', 'POST', {'username': os.environ['CATALOG_API_USER'], 'password': os.environ['CATALOG_API_PASSWORD']}))
    token = login['accessToken']
    if os.environ.get('CATALOG_READ_USER'):
        reader = ok(request('/admin-api/system/auth/login', 'POST', {'username': os.environ['CATALOG_READ_USER'], 'password': os.environ['CATALOG_READ_PASSWORD']}))
        read_token = reader['accessToken']
        ok(request('/admin-api/product/cocoflash/page?pageNo=1&pageSize=10', token=read_token))
        assert ok(request('/admin-api/product/cocoflash/sync-status', token=read_token))['source'] == 'local-synthetic'
        assert request('/admin-api/product/cocoflash/sync', 'POST', {}, read_token).get('code') != 0
    if os.environ.get('CATALOG_OTHER_USER'):
        other = ok(request('/admin-api/system/auth/login', 'POST', {'username': os.environ['CATALOG_OTHER_USER'], 'password': os.environ['CATALOG_OTHER_PASSWORD']}))
        assert request('/admin-api/product/cocoflash/page?pageNo=1&pageSize=10', token=other['accessToken']).get('code') != 0
    synced = ok(request('/admin-api/product/cocoflash/sync', 'POST', {}, token))
    assert synced['products'] >= 4 and synced['skus'] >= 8
    api_document = request('/v3/api-docs/product')
    schema = api_document['components']['schemas']
    assert schema['CustomerProduct']['properties']['registration'].get('nullable') is True
    assert '/app-api/product/cocoflash/demo-document.txt' in api_document['paths']
    null_fields = {'Prices': ('retailFen', 'storeFen', 'wholesaleFen'),
                   'StaffSku': ('availableBoxes',), 'Registration': ('validUntil',)}
    for model, fields in null_fields.items():
        for field in fields:
            assert schema[model]['properties'][field].get('nullable') is True, model + '.' + field
    draft_example = ok(request('/admin-api/product/cocoflash/page?pageNo=1&pageSize=20&q=TEST-D', token=token))['list'][0]
    assert draft_example['registration']['validUntil'] is None
    assert draft_example['skus'][0]['availableBoxes'] is None
    assert all(draft_example['skus'][0]['prices'][key] is None for key in null_fields['Prices'])
    draft = ok(request('/admin-api/product/cocoflash/page?pageNo=1&pageSize=2&status=DRAFT', token=token))
    assert all(p['status'] == 'DRAFT' for p in draft['list'])
    issues = ok(request('/admin-api/product/cocoflash/page?pageNo=1&pageSize=2&issue=RETAIL_PRICE_MISSING', token=token))
    assert all(any(i['code'] == 'RETAIL_PRICE_MISSING' for i in p['issues']) for p in issues['list'])
    page = ok(request('/admin-api/product/cocoflash/page?pageNo=1&pageSize=100&q=TEST-C', token=token))
    product = next(p for p in page['list'] if p['sourceCode'] == 'TEST-C')
    sku = product['skus'][0]
    edit = {'id': product['id'], 'version': product['version'], 'displayName': '本地测试护理盒', 'description': '',
            'image': product['image'], 'category': product['category'], 'sort': product['sort'],
            'registration': product['registration'], 'prices': [{'skuId': sku['id'], 'retailFen': 100, 'storeFen': None, 'wholesaleFen': None}]}
    unsafe = dict(edit, image='https://example.invalid/x.jpg')
    assert request('/admin-api/product/cocoflash/presentation', 'PUT', unsafe, token).get('code') == 400
    changed = ok(request('/admin-api/product/cocoflash/presentation', 'PUT', edit, token))
    stale = request('/admin-api/product/cocoflash/presentation', 'PUT', edit, token)
    assert stale.get('code') == 409, stale
    publish = {'id': product['id'], 'version': changed['version'], 'skuIds': [sku['id']], 'published': True}
    published = ok(request('/admin-api/product/cocoflash/publication', 'PUT', publish, token))
    assert published['status'] == 'ON_SALE'
    old_sale = request('/admin-api/product/store-product/sale?id=' + str(product['id']) + '&type=1', token=token)
    assert old_sale.get('code') != 0 and '商品写入' in old_sale.get('msg', ''), old_sale
    blocked = request('/admin-api/product/store-product/delete?id=' + str(product['id']), 'DELETE', token=token)
    assert blocked.get('code') != 0, blocked
    assert ok(request('/admin-api/product/cocoflash/detail?id=' + str(product['id']), token=token))['id'] == product['id']
    customer = ok(request('/app-api/product/cocoflash/catalog?q=%E6%9C%AC%E5%9C%B0%E6%B5%8B%E8%AF%95'))
    assert len(customer) == 1 and customer[0]['skus'][0]['priceFen'] == 100
    assert 'registration' in customer[0] and customer[0]['registration'] is None
    assert 'wholesaleFen' not in json.dumps(customer) and 'erpSkuCode' not in json.dumps(customer)
    ok(request('/admin-api/product/cocoflash/sync', 'POST', {}, token))
    repeat = ok(request('/admin-api/product/cocoflash/detail?id=' + str(product['id']), token=token))
    assert repeat['displayName'] == edit['displayName'] and repeat['status'] == 'ON_SALE'
    if os.environ.get('CATALOG_MEMBER_MOBILE'):
        member = ok(request('/app-api/member/auth/login', 'POST', {'mobile': os.environ['CATALOG_MEMBER_MOBILE'], 'password': os.environ['CATALOG_MEMBER_PASSWORD']}))
        old_order = request('/app-api/order/create', 'POST', {}, member['accessToken'])
        assert old_order.get('code') != 0 and '不支持原版订单' in old_order.get('msg', ''), old_order
        for path, method in [('/app-api/order/pay', 'POST'), ('/app-api/order/refund', 'POST'), ('/app-api/score-order/submit', 'POST'), ('/app-api/order/notify/payBack1.json', 'GET')]:
            blocked_commerce = request(path, method, {} if method == 'POST' else None, member['accessToken'])
            assert blocked_commerce.get('code') != 0 and '不支持原版订单' in blocked_commerce.get('msg', ''), blocked_commerce
        blocked_refund = request('/admin-api/order/store-order/refund', 'POST', {}, token)
        assert blocked_refund.get('code') != 0 and '不支持原版订单' in blocked_refund.get('msg', ''), blocked_refund
    print('Catalog API: login, sync, edit, stale, publication, customer privacy and repeat passed')

if __name__ == '__main__':
    main()
