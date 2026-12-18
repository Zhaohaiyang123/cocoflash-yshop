#!/usr/bin/env python3
"""Read legacy duplicate originals without merging or releasing either."""
import hashlib
import json
import os
import re
import subprocess
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlparse
from urllib.request import Request, urlopen

base=os.environ['ORDER_LEGACY_API'].rstrip('/')
database=os.environ['ORDER_LEGACY_DB']
fixture=json.loads(Path(os.environ['ORDER_LEGACY_EXPECT']).read_text())
if urlparse(base).hostname!='127.0.0.1' or not database.startswith('cocoflash_upgrade_'):
    raise SystemExit('A dedicated restored local clone is required')
quote=fixture['quoteId'];orders=fixture['orders'];keys=fixture['keys']
assert re.fullmatch('[0-9a-f]{32}',quote) and len(orders)==len(keys)==2
assert all(re.fullmatch('[0-9a-f]{32}',value) for value in orders)
assert all(re.fullmatch('[A-Za-z0-9_-]{8,128}',pair[0]) and pair[1] in orders for pair in keys)
cmd=[os.environ['ORDER_MYSQL_BIN'],'--defaults-file='+os.environ['ORDER_MYSQL_DEFAULTS'],
     '--no-login-paths','--protocol=TCP','--host=127.0.0.1','--port='+os.environ['ORDER_MYSQL_PORT'],
     '--batch','--skip-column-names',database]
def sql(query):
    r=subprocess.run(cmd,input=query,text=True,capture_output=True)
    if r.returncode:raise AssertionError('Clone readback failed')
    return r.stdout.strip()
def digest(query):return hashlib.sha256(sql(query).encode()).hexdigest()
def call(path,method='GET',body=None,token=None):
    headers={'tenant-id':str(fixture['tenant']),'Content-Type':'application/json'}
    if token:headers['Authorization']='Bearer '+token
    request=Request(base+path,data=None if body is None else json.dumps(body).encode(),method=method,headers=headers)
    try:
        with urlopen(request,timeout=25) as r:return json.load(r)
    except HTTPError as r:return json.load(r)
def ok(value):
    if value.get('code')!=0:raise AssertionError('Legacy API returned code '+str(value.get('code')))
    return value['data']
checks={'orders':'SELECT * FROM cocoflash_purchase_order ORDER BY order_no',
        'lines':'SELECT * FROM cocoflash_purchase_order_line ORDER BY order_no,sku_id',
        'sales':'SELECT * FROM cocoflash_mock_sale ORDER BY order_no',
        'sale_lines':'SELECT * FROM cocoflash_mock_sale_line ORDER BY order_no,sku_id',
        'stock':'SELECT * FROM cocoflash_mock_inventory ORDER BY erp_instance,erp_sku_id'}
before={name:digest(query) for name,query in checks.items()}
intent_before=int(sql('SELECT COUNT(*) FROM cocoflash_order_intent'))
auth=ok(call('/app-api/member/auth/login','POST',{'mobile':os.environ['ORDER_LEGACY_MOBILE'],'password':os.environ['ORDER_LEGACY_PASSWORD']}))['accessToken']
for key,number in keys:
    result=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':quote,'submissionKey':key},auth))
    assert result['orderCreated'] and result['orderNo']==number
    assert ok(call('/app-api/order/cocoflash/detail?orderNo='+number,token=auth))['orderNo']==number
key=os.environ.get('ORDER_LEGACY_TEST_KEY','legacy-ambiguous-test-001')
assert re.fullmatch('[A-Za-z0-9_-]{8,128}',key)
result=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':quote,'submissionKey':key},auth))
assert result=={'code':'QUOTE_ORDER_AMBIGUOUS','orderCreated':False}
assert ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':quote,'submissionKey':key},auth))==result
assert {name:digest(query) for name,query in checks.items()}==before
assert int(sql('SELECT COUNT(*) FROM cocoflash_order_intent'))==intent_before+1
quoted="'"+orders[0]+"','"+orders[1]+"'"
assert sql('SELECT COUNT(*),SUM(locked_boxes),SUM(released_boxes) FROM cocoflash_mock_sale_line WHERE order_no IN ('+quoted+')')=='2\t4\t0'
print('Legacy duplicate HTTP: both old keys retained original numbers, new key held, 5/5 data sets and four locked boxes unchanged')
