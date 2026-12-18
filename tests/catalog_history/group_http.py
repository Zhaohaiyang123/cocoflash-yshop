#!/usr/bin/env python3
"""Run only after the catalog gate, against its disposable synthetic service."""
import os, sys, urllib.parse
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from catalog_api_check import request, ok, BASE
u = urllib.parse.urlparse(BASE)
if u.scheme != 'http' or u.hostname not in ('127.0.0.1', 'localhost') or u.port in (None, 48712, 5192, 5193):
    raise SystemExit('Refusing non-disposable endpoint')
base='/admin-api/product/cocoflash'
def login(user, password):
    return ok(request('/admin-api/system/auth/login','POST',{'username':os.environ[user],'password':os.environ[password]}))['accessToken']
t=login('CATALOG_API_USER','CATALOG_API_PASSWORD')
assert ok(request(base+'/sync-status',token=t))['source']=='local-synthetic', 'Expected synthetic source'
r=login('CATALOG_READ_USER','CATALOG_READ_PASSWORD')
assert request(base+'/display-group?id=1',token=None).get('code') != 0
products=ok(request(base+'/page?pageNo=1&pageSize=100',token=t))['list']
products=[p for p in products if p['sourceCode'].startswith('TEST-')]
assert len(products)>=4
p=next(x for x in products if x['sourceCode']=='TEST-C')
# Generate a fresh record after capturing the first page, then check its anchor.
hpath=base+'/history-page?id='+str(p['id'])
first=ok(request(hpath+'&pageNo=1&pageSize=1',token=t))
assert isinstance(first['anchor'],str) and len(first['list'])<=1
sku=p['skus'][0]
edit={'id':p['id'],'version':p['version'],'displayName':p['displayName'],'description':p['description'],'image':p['image'],'category':p['category'],'sort':p['sort'],'registration':p['registration'],'prices':[{'skuId':sku['id'],'retailFen':201,'storeFen':None,'wholesaleFen':None}]}
updated=ok(request(base+'/presentation','PUT',edit,t))
second=ok(request(hpath+'&pageNo=2&pageSize=1&anchor='+first['anchor'],token=t))
assert second['anchor']==first['anchor'] and second['total']==first['total']
assert all(int(x['id'])<=int(first['anchor']) for x in second['list'])
assert request(hpath+'&pageSize=51',token=t).get('code') != 0
assert request(hpath+'&anchor=-1',token=t).get('code') != 0
products=[updated if x['id']==p['id'] else x for x in products]
pair=[next(x for x in products if x['sourceCode']==name) for name in ('TEST-A','TEST-B')]
category=pair[0]['categoryId']
reg={'required':True,'number':'TEST-DEMO','documentUrl':'/app-api/product/cocoflash/demo-document','validUntil':'2090-01-01'}
prepared=[]
for product in pair:
    prices=[{'skuId':sku['id'],'retailFen':100+idx*10,'storeFen':80+idx*10,'wholesaleFen':60+idx*10} for idx,sku in enumerate(product['skus'])]
    edit={'id':product['id'],'version':product['version'],'displayName':product['displayName'],'description':product['description'],'image':'/app-api/product/cocoflash/image/a.jpg','category':product['category'],'categoryId':category,'sort':product['sort'],'registration':reg,'prices':prices}
    item=ok(request(base+'/presentation','PUT',edit,t))
    good=next(sku for sku in item['skus'] if sku['erpSkuCode'] in ('TEST-A01','TEST-B01'))
    item=ok(request(base+'/publication','PUT',{'id':item['id'],'version':item['version'],'skuIds':[good['id']],'published':True},t))
    prepared.append(item)
pair=prepared
a,b=pair; skus=[s for x in pair for s in x['skus'] if s['active']]
assert len(skus)>=2
vals=[str(i) for i in range(len(skus))]
body={'id':a['id'],'version':0,'products':[{'id':x['id'],'version':x['version']} for x in pair], 'dimensions':[{'key':'power','name':'光度','unit':'','values':vals+['missing']}], 'assignments':[{'skuId':s['id'],'values':{'power':v}} for s,v in zip(skus,vals)]}
gpath=base+'/display-group'
assert request(gpath,'PUT',body,r).get('code')!=0
bad=dict(body,assignments=body['assignments'][:-1])
assert request(gpath,'PUT',bad,t).get('code')!=0
bad=dict(body,assignments=body['assignments']+[body['assignments'][0]])
assert request(gpath,'PUT',bad,t).get('code')!=0
saved=ok(request(gpath,'PUT',body,t))
assert request(gpath,'PUT',body,t).get('code')!=0
read=ok(request(gpath+'?id='+str(b['id']),token=t))
assert read['id']==a['id'] and len(read['assignments'])==len(skus)
assert {x['skuId'] for x in read['assignments']}=={s['id'] for s in skus}
public=ok(request('/app-api/product/cocoflash/catalog'))
matching=[x for x in public if any(y['id'] in {s['id'] for s in skus} for y in x['skus'])]
assert len(matching)==1
visible=matching[0]
for member in pair:
    expected=next(s for s in member['skus'] if s['erpSkuCode'] in ('TEST-A01','TEST-B01'))
    selected=next(s for s in visible['skus'] if s['id']==expected['id'])
    assert selected['priceFen']==expected['prices']['retailFen']
    assert selected['values']==next(x['values'] for x in body['assignments'] if x['skuId']==expected['id'])
clear={'id':a['id'],'version':saved['version'],'products':[{'id':x['id'],'version':x['version']} for x in pair], 'dimensions':[], 'assignments':[]}
ok(request(gpath,'PUT',clear,t))
assert not ok(request(gpath+'?id='+str(a['id']),token=t))['assignments']
print('PASS isolated history anchor, roles, invalid assignments, stale update and SKU projection')
