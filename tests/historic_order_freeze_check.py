#!/usr/bin/env python3
"""Check two pre-existing originals against an explicitly isolated local clone.

Set HISTORIC_API, HISTORIC_DB, HISTORIC_MYSQL_BIN, HISTORIC_MYSQL_DEFAULTS,
HISTORIC_MYSQL_PORT, HISTORIC_FIXTURE, HISTORIC_MOBILE, HISTORIC_PASSWORD.
Run against the same pristine clone before and after server restart. Never use production.
"""
import hashlib
import json
import os
import re
import subprocess
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.parse import urlparse
from urllib.request import Request, urlopen

api = os.environ['HISTORIC_API'].rstrip('/')
db = os.environ['HISTORIC_DB']
if urlparse(api).hostname != '127.0.0.1' or not re.fullmatch(r'cocoflash_upgrade_[0-9]{8}_[0-9]{6}', db):
    raise SystemExit('Expected an isolated loopback historic upgrade clone')
f = json.loads(Path(os.environ['HISTORIC_FIXTURE']).read_text())
quote, numbers = f['quoteId'], f['orders']
assert re.fullmatch('[0-9a-f]{32}', quote) and len(set(numbers)) == 2 and all(re.fullmatch('[0-9a-f]{32}', n) for n in numbers)

def sql(statement):
    args = [os.environ['HISTORIC_MYSQL_BIN'], '--defaults-file='+os.environ['HISTORIC_MYSQL_DEFAULTS'], '--no-login-paths', '--protocol=TCP', '--host=127.0.0.1', '--port='+os.environ['HISTORIC_MYSQL_PORT'], '--batch', '--skip-column-names', db]
    result = subprocess.run(args, input=statement, text=True, capture_output=True)
    if result.returncode: raise AssertionError('Historic isolated database query failed')
    return result.stdout

def call(path, body=None, token=None):
    headers={'tenant-id':'1','Content-Type':'application/json'}
    if token: headers['Authorization']='Bearer '+token
    req=Request(api+path, data=None if body is None else json.dumps(body).encode(), headers=headers)
    with urlopen(req, timeout=30) as response: return json.load(response)

def ok(result, stage):
    assert result.get('code') == 0, stage + ': request failed'
    return result['data']

a=','.join("'"+n+"'" for n in numbers)
queries={table: 'SELECT * FROM '+table+' WHERE order_no IN ('+a+') ORDER BY '+order for table,order in [
    ('cocoflash_purchase_order','order_no'), ('cocoflash_purchase_order_line','order_no,sku_id'),
    ('cocoflash_mock_sale','order_no'), ('cocoflash_mock_sale_line','order_no,sku_id'),
    ('cocoflash_mock_wechat_trade','order_no'), ('cocoflash_payment_receipt','order_no'),
    ('cocoflash_mock_refund','order_no'), ('cocoflash_mock_handoff','order_no')]}
queries['inventory']='SELECT * FROM cocoflash_mock_inventory ORDER BY erp_instance,erp_sku_id'
def facts(): return {key:hashlib.sha256(sql(query).encode()).hexdigest() for key,query in queries.items()}
raw=sql('SELECT s.state,SUM(l.locked_boxes),SUM(l.released_boxes) FROM cocoflash_mock_sale s JOIN cocoflash_mock_sale_line l USING(order_no) WHERE s.order_no IN ('+a+') GROUP BY s.order_no ORDER BY s.order_no').splitlines()
assert len(raw)==2 and all(x.split('\t') == ['LOCKED','2','0'] for x in raw), 'Expected both historic sales locked with two boxes each'
before=facts()
checkpoint = os.environ.get('HISTORIC_CHECKPOINT')
if checkpoint and Path(checkpoint).exists():
    assert json.loads(Path(checkpoint).read_text()) == before, 'Historic facts changed since previous process'
token=ok(call('/app-api/member/auth/login', {'mobile':os.environ['HISTORIC_MOBILE'],'password':os.environ['HISTORIC_PASSWORD']}), 'member login')['accessToken']
root='/app-api/order/cocoflash/'
def view(value, no):
    assert value['orderNo']==no and value['state']=='HISTORIC_REVIEW' and value['reason'] and not value['canPay'], 'Expected original with explicit historic review'
    assert value['originalState'] and 'cancelRequested' in value, 'Original facts missing'
    assert value.get('retailLensConsent') is None, 'Historic original must not acquire invented consent'
for key,no in f['keys']:
    view(ok(call(root+'submit', {'quoteId':quote,'submissionKey':key},token),'old key'),no)
new=ok(call(root+'submit', {'quoteId':quote,'submissionKey':'historic-review-check-20261211'},token),'new key')
assert new == {'code':'QUOTE_ORDER_AMBIGUOUS','orderCreated':False}, 'New key must not choose an original'
items=ok(call(root+'list?page=1&pageSize=100',token=token),'list')
for no in numbers:
    view(next(v for v in items if v['orderNo']==no),no)
    with ThreadPoolExecutor(max_workers=4) as pool:
        results=list(pool.map(lambda _:ok(call(root+'detail?orderNo='+no,token=token),'detail'),range(4)))
    for result in results: view(result,no)
    for action in ('cancel','payment/refresh'):
        view(ok(call(root+action, {'orderNo':no},token),action),no)
    for action,body in [('payment/prepare',{'orderNo':no}),('payment/mock-confirm',{'orderNo':no,'requestId':'historic-test'}),('restore-cart',{'orderNo':no,'restoreKey':'historic-check-key'})]:
        response=call(root+action,body,token)
        assert response.get('code') != 0 and '核实' in response.get('msg',''), action+': expected review error'
assert facts()==before, 'Historic order, funds, sale or inventory changed'
if checkpoint: Path(checkpoint).write_text(json.dumps(before, sort_keys=True))
print('PASS: 2 historic originals, 4 held boxes, actions and concurrent reads preserved')
