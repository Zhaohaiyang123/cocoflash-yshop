#!/usr/bin/env python3
"""Exercise buyer-specific catalog prices and checkout on an isolated local fixture."""
import json
import os
from pathlib import Path
from urllib.parse import urlparse
from urllib.request import Request, urlopen
from urllib.error import HTTPError

base = os.environ['BUYER_API_URL'].rstrip('/')
if urlparse(base).hostname != '127.0.0.1' or not os.environ['BUYER_API_DATABASE'].startswith('buyer_'):
    raise SystemExit('Checkout checks require the dedicated local quote fixture')

def call(path, method='GET', body=None, token=None, content_type='application/json'):
    headers = {'tenant-id': '1', 'Content-Type': content_type}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    data = json.dumps(body).encode() if isinstance(body, (dict, list)) else body
    request = Request(base + path, data=data, method=method, headers=headers)
    try:
        with urlopen(request, timeout=25) as response:
            status, raw = response.status, response.read()
    except HTTPError as response:
        status, raw = response.code, response.read()
    try:
        return json.loads(raw)
    except ValueError:
        return {'code': status, 'msg': 'Unexpected response'}

def ok(value, step):
    if value.get('code') != 0:
        raise AssertionError(step + ' failed with code ' + str(value.get('code')))
    return value.get('data')

def login(path, body):
    return ok(call(path, 'POST', body), 'login')['accessToken']

password = os.environ['BUYER_API_PASSWORD']
admin = login('/admin-api/system/auth/login', {'username': 'admin', 'password': password})
read = login('/admin-api/system/auth/login', {'username': os.environ['CATALOG_READ_USER'], 'password': password})
users = [login('/app-api/member/auth/login', {'mobile': os.environ['QUOTE_MOBILE_' + str(n)], 'password': password}) for n in (1, 2, 3)]
app = '/app-api/member/cocoflash/'
staff = '/admin-api/member/cocoflash/qualification/'
image = (Path(__file__).resolve().parents[1] / 'proto/assets/demo-products.jpg').read_bytes()
boundary = 'LocalQuoteFixtureBoundary'
upload = (('--' + boundary + '\r\nContent-Disposition: form-data; name="file"; filename="proof.jpg"\r\n'
           'Content-Type: image/jpeg\r\n\r\n').encode() + image + ('\r\n--' + boundary + '--\r\n').encode())
for index, role in enumerate(('WHOLESALE', 'STORE')):
    proof = ok(call(app + 'proof', 'POST', upload, users[index], 'multipart/form-data; boundary=' + boundary), 'proof')['id']
    application = ok(call(app + 'application', 'POST', {'version': 0, 'role': role,
        'businessName': 'Local Quote Buyer ' + str(index), 'businessCode': 'QUOTE-FIXTURE-' + str(index),
        'contactName': 'Sample Contact', 'contactPhone': '13900006124',
        'businessScope': 'Synthetic sample', 'validUntil': '2099-12-31', 'proofId': proof}, users[index]), 'application')
    ok(call(staff + 'review', 'PUT', {'id': application['id'], 'version': 1, 'decision': 'APPROVE',
        'reason': '', 'existingSubjectId': None, 'verifiedIdentity': True, 'verifiedScope': True}, admin), 'review')
assert [ok(call(app + 'buyer', token=u), 'buyer')['role'] for u in users] == ['WHOLESALE', 'STORE', 'RETAIL']
addresses=[]
for n, token in enumerate(users):
    address=ok(call('/app-api/address/addAndEdit', 'POST', {'realName':'Sample Recipient',
        'address':'Synthetic District', 'detail':'Synthetic Street '+str(n), 'phone':'13900006124',
        'postCode':'', 'isDefault':1}, token), 'address')
    addresses.append(address)
assert len(set(addresses)) == 3
assert call('/app-api/address/del/'+str(addresses[1]), 'POST', {}, users[0]).get('code') != 0
assert call('/app-api/address/default/set/'+str(addresses[1]), 'POST', {}, users[0]).get('code') != 0
assert call('/app-api/address/addAndEdit', 'POST', {'id':str(addresses[1]),'realName':'Sample',
    'address':'Synthetic','detail':'Sample','phone':'13900006124','isDefault':1}, users[0]).get('code') != 0

quote_path='/app-api/order/cocoflash/quote'
unconfigured=ok(call(quote_path,'POST',{'addressId':addresses[0], 'lines':[{'skuId':1,'boxes':1}]},users[0]), 'unconfigured quote')['snapshot']
assert unconfigured['ruleVersion'] is None and unconfigured['freightFen'] is None and not unconfigured['canSubmit']
rule_path='/admin-api/order/cocoflash/rule'
assert ok(call(rule_path, token=admin), 'empty rule') is None
assert call(rule_path, 'PUT', {'version':0, 'wholesaleMinimum':10, 'freightFen':800}, read).get('code') != 0
rule=ok(call(rule_path, 'PUT', {'version':0, 'wholesaleMinimum':10, 'freightFen':800}, admin), 'rule')
assert rule['version']==1 and rule['procurementReturnDays']==7
for invalid in (0, -1, 1.5, 2147483648, '7'):
    assert call(rule_path, 'PUT', {'version':1, 'wholesaleMinimum':10, 'freightFen':800, 'procurementReturnDays':invalid}, admin).get('code') != 0
rule=ok(call(rule_path, 'PUT', {'version':1, 'wholesaleMinimum':10, 'freightFen':800, 'procurementReturnDays':14}, admin), 'term update')
assert rule['procurementReturnDays']==14
assert call(rule_path, 'PUT', {'version':1, 'wholesaleMinimum':10, 'freightFen':800, 'procurementReturnDays':7}, admin).get('code') != 0
rule=ok(call(rule_path, 'PUT', {'version':rule['version'], 'wholesaleMinimum':10, 'freightFen':800}, admin), 'legacy update')
assert rule['procurementReturnDays']==14
history=ok(call(rule_path+'/history', token=admin), 'history')
assert [item['procurementReturnDays'] for item in history[:3]] == [14,14,7]
assert all(item['updatedBy'] and item['updatedAt'] for item in history[:3])
assert call(rule_path, 'PUT', {'version':0, 'wholesaleMinimum':10, 'freightFen':800}, admin).get('code') != 0

page=ok(call('/admin-api/product/cocoflash/page?pageNo=1&pageSize=100',token=admin),'products')
products={item['sourceCode']: item for item in page['list']}
assert {'TEST-A','TEST-B','TEST-C'}.issubset(products)
skus=[]
for code, expected in [('TEST-A','TEST-A01'),('TEST-B','TEST-B01'),('TEST-C','TEST-C01')]:
    product=products[code]
    chosen=next(s for s in product['skus'] if s['erpSkuCode']==expected)
    prices=[]
    for sku in product['skus']:
        price=3200 if code=='TEST-C' else 2800
        prices.append({'skuId':sku['id'],'retailFen':4500,'storeFen':3500,'wholesaleFen':price})
    registration=product['registration']
    if registration['required']:
        registration={'required':True,'number':'LOCAL-TEST','documentUrl':'/app-api/product/cocoflash/demo-document','validUntil':'2090-01-01'}
    edit={'id':product['id'],'version':product['version'],'displayName':product['displayName'],
          'description':product['description'],'image':product['image'],'category':product['category'],
          'sort':product['sort'],'registration':registration,'prices':prices}
    changed=ok(call('/admin-api/product/cocoflash/presentation','PUT',edit,admin),'pricing')
    ok(call('/admin-api/product/cocoflash/publication','PUT',{'id':product['id'],'version':changed['version'],
        'skuIds':[chosen['id']],'published':True},admin),'publish')
    skus.append(chosen['id'])

def visible(token):
    products=ok(call('/app-api/product/cocoflash/catalog',token=token),'catalog')
    return {sku['id']:sku for product in products for sku in product['skus']}
assert visible(None)[skus[0]]['priceFen']==4500
assert [visible(token)[skus[0]]['priceFen'] for token in users]==[2800,3500,4500]
preview=ok(call('/admin-api/product/cocoflash/buyer-preview?role=WHOLESALE',token=admin),'staff preview')
assert any(sku['id']==skus[0] and sku['priceFen']==2800 for p in preview for sku in p['skus'])

def quote(user, address, lines, previous=None):
    body={'addressId':address,'lines':lines}
    if previous:body['previousQuoteId']=previous
    return ok(call(quote_path,'POST',body,user),'quote')
lines=[{'skuId':skus[0],'boxes':3},{'skuId':skus[1],'boxes':2},{'skuId':skus[2],'boxes':5}]
wholesale=quote(users[0],addresses[0],lines)
s=wholesale['snapshot']
assert (s['role'],s['boxes'],s['missingBoxes'],s['goodsFen'],s['freightFen'],s['totalFen'],s['canSubmit'])==('WHOLESALE',10,0,30000,800,30800,True)
assert s['procurementReturnDays']==14
assert all(line['erpInstance'] and line['erpSkuId'] for line in s['lines'])
assert quote(users[0],addresses[0],lines,wholesale['quoteId'])['requiresConfirmation'] is False
nine=quote(users[0],addresses[0],[*lines[:2],{'skuId':skus[2],'boxes':4}])['snapshot']
assert nine['boxes']==9 and nine['missingBoxes']==1 and not nine['canSubmit']
store=quote(users[1],addresses[1],[{'skuId':skus[0],'boxes':1}])['snapshot']
assert store['procurementReturnDays']==14
assert 'procurementReturnDays' not in quote(users[2],addresses[2],[{'skuId':skus[0],'boxes':1}])['snapshot']
assert store['role']=='STORE' and store['goodsFen']==3500 and store['canSubmit']
merged=quote(users[0],addresses[0],[{'skuId':skus[0],'boxes':1},{'skuId':skus[0],'boxes':2}])['snapshot']
assert len(merged['lines'])==1 and merged['lines'][0]['boxes']==3
assert call(quote_path,'POST',{'addressId':addresses[1],'lines':lines},users[0]).get('code') != 0
assert call(quote_path,'POST',{'addressId':addresses[0],'lines':[{'skuId':skus[0],'boxes':1.5}]},users[0]).get('code') != 0
assert call(quote_path,'POST',{'addressId':addresses[0],'lines':[{'skuId':skus[0],'boxes':0}]},users[0]).get('code') != 0
assert call(quote_path,'POST',{'addressId':addresses[1],'lines':lines,'previousQuoteId':wholesale['quoteId']},users[1]).get('code') != 0
rule=ok(call(rule_path,'PUT',{'version':rule['version'],'wholesaleMinimum':12,'freightFen':900,'procurementReturnDays':7},admin),'updated rule')
changed=quote(users[0],addresses[0],lines,wholesale['quoteId'])
assert rule['procurementReturnDays']==changed['snapshot']['procurementReturnDays']==7
assert changed['requiresConfirmation'] and changed['snapshot']['missingBoxes']==2 and changed['snapshot']['freightFen']==900
assert [visible(token)[skus[0]]['availableBoxes'] for token in users]==[12,12,12]
product=ok(call('/admin-api/product/cocoflash/detail?id='+str(products['TEST-A']['id']),token=admin),'current product')
prices=[{'skuId':item['id'], **item['prices']} for item in product['skus']]
next(item for item in prices if item['skuId']==skus[0])['wholesaleFen']=2900
ok(call('/admin-api/product/cocoflash/presentation','PUT',{'id':product['id'],'version':product['version'],
    'displayName':product['displayName'],'description':product['description'],'image':product['image'],
    'category':product['category'],'sort':product['sort'],'registration':product['registration'],'prices':prices},admin),'price change')
price_changed=quote(users[0],addresses[0],lines,changed['quoteId'])
assert price_changed['requiresConfirmation'] and price_changed['snapshot']['goodsFen']==30300
product=ok(call('/admin-api/product/cocoflash/detail?id='+str(products['TEST-C']['id']),token=admin),'current product')
prices=[{'skuId':item['id'], **item['prices']} for item in product['skus']]
prices[0]['wholesaleFen']=None
ok(call('/admin-api/product/cocoflash/presentation','PUT',{'id':product['id'],'version':product['version'],
    'displayName':product['displayName'],'description':product['description'],'image':product['image'],
    'category':product['category'],'sort':product['sort'],'registration':product['registration'],'prices':prices},admin),'missing tier')
assert visible(users[0])[skus[2]]['priceFen'] is None and not visible(users[0])[skus[2]]['buyable']
assert visible(users[1])[skus[2]]['priceFen']==3500 and visible(users[1])[skus[2]]['buyable']
missing=quote(users[0],addresses[0],lines,price_changed['quoteId'])
assert missing['requiresConfirmation'] and not missing['snapshot']['canSubmit'] and missing['snapshot']['boxes']==5
assert [visible(token)[skus[0]]['availableBoxes'] for token in users]==[12,12,12]
print('Checkout HTTP: roles, two retail/store/wholesale boundaries, private address, integer boxes, stable quote and rule change passed')
