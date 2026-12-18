#!/usr/bin/env python3
"""Run only against a newly initialized, isolated synthetic catalog database."""
from concurrent.futures import ThreadPoolExecutor
from threading import Barrier
from urllib.parse import quote
from urllib.request import urlopen
import os
from catalog_api_check import BASE, ok, request


def main():
    token = ok(request('/admin-api/system/auth/login', 'POST',
                       {'username': os.environ['CATALOG_API_USER'], 'password': os.environ['CATALOG_API_PASSWORD']}))['accessToken']
    first = ok(request('/admin-api/product/cocoflash/page?pageNo=1&pageSize=100', token=token))
    assert first['total'] == 0, 'Requires a pristine catalog'
    barrier = Barrier(4)
    def sync(_):
        barrier.wait(timeout=20)
        return ok(request('/admin-api/product/cocoflash/sync', 'POST', {}, token))
    with ThreadPoolExecutor(max_workers=4) as pool:
        results = list(pool.map(sync, range(4)))
    assert all(r['products'] == 6 for r in results), results
    items = ok(request('/admin-api/product/cocoflash/page?pageNo=1&pageSize=100', token=token))
    assert items['total'] == 6 and len({x['id'] for x in items['list']}) == 6
    assert all(x['status'] == 'DRAFT' and x['version'] == 0 for x in items['list'])
    assert ok(request('/app-api/product/cocoflash/catalog')) == []
    for path in ['/app-api/product/products', '/app-api/product/detail/' + str(items['list'][0]['id'])]:
        assert request(path).get('code') != 0
    for value in ['TEST-C', 'TEST-C01', '6900000000011', '随行护理盒']:
        page = ok(request('/admin-api/product/cocoflash/page?pageNo=1&pageSize=20&q=' + quote(value), token=token))
        assert page['total'] == 1 and page['list'][0]['sourceCode'] == 'TEST-C', (value, page)
    assert ok(request('/admin-api/product/cocoflash/page?pageNo=1&pageSize=20&q=NO-SUCH-ITEM', token=token))['total'] == 0
    assert ok(request('/admin-api/product/cocoflash/page?pageNo=1&pageSize=20&status=DRAFT', token=token))['total'] == 6
    assert ok(request('/admin-api/product/cocoflash/page?pageNo=1&pageSize=20&issue=RETAIL_PRICE_MISSING', token=token))['total'] == 6
    product = next(x for x in items['list'] if x['sourceCode'] == 'TEST-C')
    ok(request('/admin-api/product/cocoflash/sync', 'POST', {}, token))
    replay = ok(request('/admin-api/product/cocoflash/detail?id=' + str(product['id']), token=token))
    assert replay['version'] == product['version']
    sku = product['skus'][0]
    edit = {'id': product['id'], 'version': product['version'], 'displayName': '本地测试护理盒', 'description': '',
            'image': product['image'], 'category': product['category'], 'sort': product['sort'],
            'registration': product['registration'], 'prices': [{'skuId': sku['id'], 'retailFen': 100, 'storeFen': None, 'wholesaleFen': None}]}
    changed = ok(request('/admin-api/product/cocoflash/presentation', 'PUT', edit, token))
    assert changed['version'] == product['version'] + 1
    assert request('/admin-api/product/cocoflash/presentation', 'PUT', edit, token).get('code') == 409
    ok(request('/admin-api/product/cocoflash/sync', 'POST', {}, token))
    assert ok(request('/admin-api/product/cocoflash/detail?id=' + str(product['id']), token=token))['version'] == changed['version']
    lens = next(x for x in items['list'] if x['sourceCode'] == 'TEST-A')
    lens_edit = {'id': lens['id'], 'version': lens['version'], 'displayName': lens['displayName'],
                 'description': lens['description'], 'image': lens['image'], 'category': lens['category'], 'sort': lens['sort'],
                 'registration': {'required': True, 'number': 'TEST-DEMO', 'documentUrl': '/app-api/product/cocoflash/demo-document', 'validUntil': '2090-01-01'},
                 'prices': [{'skuId': item['id'], **item['prices']} for item in lens['skus']]}
    edited_lens = ok(request('/admin-api/product/cocoflash/presentation', 'PUT', lens_edit, token))
    readback = ok(request('/admin-api/product/cocoflash/detail?id=' + str(lens['id']), token=token))
    assert edited_lens['registration']['validUntil'] == readback['registration']['validUntil'] == '2090-01-01'
    assert all(item['id'] != lens['id'] for item in ok(request('/app-api/product/cocoflash/catalog')))
    lens_edit['version'] = readback['version']
    lens_edit['registration'] = readback['registration']
    second_save = ok(request('/admin-api/product/cocoflash/presentation', 'PUT', lens_edit, token))
    assert second_save['registration']['validUntil'] == '2090-01-01'
    unknown = next(s for s in second_save['skus'] if s['erpSkuCode'] == 'TEST-A03')
    lens_edit['version'] = second_save['version']
    for price in lens_edit['prices']:
        if price['skuId'] == unknown['id']:
            price['storeFen'] = 100
    priced = ok(request('/admin-api/product/cocoflash/presentation', 'PUT', lens_edit, token))
    ok(request('/admin-api/product/cocoflash/publication', 'PUT',
               {'id': lens['id'], 'version': priced['version'], 'skuIds': [unknown['id']], 'published': True}, token))
    public_lens = ok(request('/app-api/product/cocoflash/catalog?q=' + quote(lens['displayName'])))[0]
    public_sku = public_lens['skus'][0]
    assert 'availableBoxes' in public_sku and public_sku['availableBoxes'] is None
    assert 'priceFen' in public_sku and public_sku['priceFen'] is None and not public_sku['buyable']
    assert public_lens['registration'] == {'required': True, 'number': 'TEST-DEMO',
        'documentUrl': '/app-api/product/cocoflash/demo-document', 'validUntil': '2090-01-01'}
    assert 'sourceCode' not in public_lens and 'prices' not in public_sku
    with urlopen(BASE + '/app-api/product/cocoflash/demo-document.txt', timeout=30) as response:
        assert response.headers.get_content_type() == 'text/plain'
        assert '不是产品注册证' in response.read().decode('utf-8')
    lens_edit['version'] = priced['version'] + 1
    lens_edit['registration'] = dict(lens_edit['registration'], documentUrl='/admin-api/member/user/private-evidence')
    assert request('/admin-api/product/cocoflash/presentation', 'PUT', lens_edit, token).get('code') == 400
    assert 'private-evidence' not in str(ok(request('/app-api/product/cocoflash/catalog')))
    print('Fresh HTTP: 4 concurrent imports, exact identities, search, isolation, stable replay and ISO date passed')

if __name__ == '__main__':
    main()
