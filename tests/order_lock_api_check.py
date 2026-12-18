#!/usr/bin/env python3
"""Verify original-order reservation against an explicitly isolated mock supplier."""
import json
import os
import re
import subprocess
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.parse import urlparse
from urllib.request import Request, urlopen
from urllib.error import HTTPError

base = os.environ['BUYER_API_URL'].rstrip('/')
database = os.environ['BUYER_API_DATABASE']
fault = Path(os.environ['ORDER_FAULT_CONTROL']).resolve()
if urlparse(base).hostname != '127.0.0.1' or not database.startswith('buyer_') or fault.name != 'order-fault.txt':
    raise SystemExit('The order test needs the dedicated loopback mock and fixture')

def call(path, method='GET', body=None, token=None):
    headers = {'tenant-id': '1', 'Content-Type': 'application/json'}
    if token: headers['Authorization'] = 'Bearer ' + token
    req = Request(base+path,data=None if body is None else json.dumps(body).encode(),method=method,headers=headers)
    try:
        with urlopen(req,timeout=25) as response: value=json.load(response)
    except HTTPError as response:
        try: value=json.load(response)
        except ValueError: value={'code':response.code}
    return value

def ok(value, stage):
    if value.get('code') != 0: raise AssertionError(stage + ' failed with code ' + str(value.get('code')))
    return value['data']

def query(sql):
    cmd=[os.environ['ORDER_MYSQL_BIN'],'--defaults-file='+os.environ['ORDER_MYSQL_DEFAULTS'],'--no-login-paths',
         '--protocol=TCP','--host=127.0.0.1','--port='+os.environ['ORDER_MYSQL_PORT'],'--batch','--skip-column-names',database]
    result=subprocess.run(cmd,input=sql,text=True,capture_output=True)
    if result.returncode: raise AssertionError('Own mock readback failed')
    return result.stdout.strip()

def stock(code):
    assert code in ('TEST-A01','TEST-B01','TEST-C01')
    value=query("SELECT available_boxes FROM cocoflash_mock_inventory WHERE erp_instance='local-synthetic' AND erp_sku_id='"+code+"'")
    return int(value)

def login(path,body): return ok(call(path,'POST',body),'login')['accessToken']
password=os.environ['BUYER_API_PASSWORD']
admin=login('/admin-api/system/auth/login',{'username':'admin','password':password})
users=[login('/app-api/member/auth/login',{'mobile':os.environ['ORDER_MOBILE_'+str(n)],'password':password}) for n in (1,2,3)]
addresses=[]
for n,token in enumerate(users):
    addresses.append(ok(call('/app-api/address/addAndEdit','POST',{'realName':'Sample Recipient','address':'Synthetic District',
        'detail':'Test Street '+str(n),'phone':'13900006127','isDefault':1,'postCode':''},token),'address'))
page=ok(call('/admin-api/product/cocoflash/page?pageNo=1&pageSize=100',token=admin),'staff products')
products={p['sourceCode']:p for p in page['list']}
def sku(code,real): return next(s['id'] for s in products[code]['skus'] if s['erpSkuCode']==real)
a,b=sku('TEST-A','TEST-A01'),sku('TEST-B','TEST-B01')
assert (stock('TEST-A01'),stock('TEST-B01'))==(20,1)
quote_path='/app-api/order/cocoflash/quote'
submit_path='/app-api/order/cocoflash/submit'

def quote(index, lines):
    data=ok(call(quote_path,'POST',{'addressId':addresses[index],'lines':lines},users[index]),'quote')
    assert data['snapshot']['canSubmit']
    return data['quoteId']

def submit(index,q,key): return ok(call(submit_path,'POST',{'quoteId':q,'submissionKey':key,'retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},users[index]),'submit')
def detail(index,no): return ok(call('/app-api/order/cocoflash/detail?orderNo='+no,token=users[index]),'detail')
def count_sale(no):
    assert re.fullmatch(r'(?:[0-9a-f]{32}|[1-9][0-9]{0,18})',no)
    return int(query("SELECT COUNT(*) FROM cocoflash_mock_sale WHERE order_no='"+no+"'"))

def sale_lines(no):
    assert re.fullmatch(r'(?:[0-9a-f]{32}|[1-9][0-9]{0,18})',no)
    return query("SELECT COUNT(*),SUM(locked_boxes),SUM(released_boxes) FROM cocoflash_mock_sale_line WHERE order_no='"+no+"'")

try:
    fault.write_text('OK')
    q=quote(0,[{'skuId':a,'boxes':2}])
    with ThreadPoolExecutor(max_workers=2) as pool:
        orders=list(pool.map(lambda _:submit(0,q,'same-intent-0001'),range(2)))
    assert orders[0]['orderNo']==orders[1]['orderNo']
    no=orders[0]['orderNo']
    assert re.fullmatch(r'[1-9][0-9]{0,18}',no)
    with ThreadPoolExecutor(max_workers=2) as pool:
        differing=list(pool.map(lambda key:submit(0,q,key),('same-quote-intent-1','same-quote-intent-2')))
    assert all(item['orderNo']==no for item in differing)
    assert submit(0,q,'same-quote-intent-later')['orderNo']==no
    assert orders[0]['state']=='WAIT_PAY' and orders[1]['state']=='WAIT_PAY'
    assert orders[0]['paymentDeadline']==orders[1]['paymentDeadline'] and orders[0]['canPay']
    assert len(orders[0]['lines'])==1 and orders[0]['lines'][0]['lineId']==orders[1]['lines'][0]['lineId']
    assert query("SELECT COUNT(*) FROM cocoflash_purchase_order_line p JOIN cocoflash_mock_sale_line l ON p.order_no=l.order_no AND p.sku_id=l.sku_id AND p.line_id=l.order_line_id WHERE p.order_no='"+no+"'")=='1'
    assert query("SELECT TIMESTAMPDIFF(SECOND,s.locked_at,o.payment_deadline) FROM cocoflash_purchase_order o JOIN cocoflash_mock_sale s ON s.order_no=o.order_no WHERE o.order_no='"+no+"'")=='900'
    assert count_sale(no)==1 and sale_lines(no)=='1\t2\t0' and stock('TEST-A01')==18
    assert detail(0,no)['paymentDeadline']==orders[0]['paymentDeadline']
    assert call('/app-api/order/cocoflash/detail?orderNo='+no,token=users[1]).get('code')!=0
    assert len(ok(call('/app-api/order/cocoflash/list?page=1&pageSize=20',token=users[0]),'list'))==1
    assert call(submit_path,'POST',{'quoteId':q,'submissionKey':'same-intent-0001','retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},users[1]).get('code')!=0

    q=quote(0,[{'skuId':a,'boxes':1},{'skuId':b,'boxes':2}])
    short=submit(0,q,'shortage-intent-01')
    assert short['state']=='SHORTAGE' and not short['canPay'] and short['paymentDeadline'] is None
    assert len(short['shortages'])==1 and short['shortages'][0]['skuId']==b and short['shortages'][0]['missingBoxes']==1
    assert sale_lines(short['orderNo'])=='2\t2\t2' and (stock('TEST-A01'),stock('TEST-B01'))==(18,1)
    assert submit(0,q,'shortage-intent-01')['orderNo']==short['orderNo'] and stock('TEST-B01')==1

    q1=quote(1,[{'skuId':b,'boxes':1}]);q2=quote(2,[{'skuId':b,'boxes':1}])
    with ThreadPoolExecutor(max_workers=2) as pool:
        one=pool.submit(submit,1,q1,'last-box-intent-01');two=pool.submit(submit,2,q2,'last-box-intent-02')
        race=[one.result(),two.result()]
    assert sorted(o['state'] for o in race)==['SHORTAGE','WAIT_PAY'] and stock('TEST-B01')==0
    assert all(count_sale(o['orderNo'])==1 for o in race)

    before=stock('TEST-A01');fault.write_text('LOSE_RESPONSE')
    q=quote(0,[{'skuId':a,'boxes':1}]);unknown=submit(0,q,'lost-response-0001')
    assert unknown['state']=='LOCK_UNKNOWN' and not unknown['canPay'] and unknown['paymentDeadline'] is None
    assert count_sale(unknown['orderNo'])==1 and stock('TEST-A01')==before-1
    resolved=detail(0,unknown['orderNo']);assert resolved['state']=='WAIT_PAY' and resolved['paymentDeadline']
    assert detail(0,unknown['orderNo'])['paymentDeadline']==resolved['paymentDeadline']
    held=ok(call('/app-api/order/cocoflash/cancel','POST',{'orderNo':unknown['orderNo']},users[0]),'cancel')
    assert held['state']=='CANCELLED' and not held['canPay'] and stock('TEST-A01')==before

    before=stock('TEST-A01');q=quote(1,[{'skuId':a,'boxes':1}]);unknown=submit(1,q,'cancel-lost-000001')
    assert unknown['state']=='LOCK_UNKNOWN'
    cancelled=ok(call('/app-api/order/cocoflash/cancel','POST',{'orderNo':unknown['orderNo']},users[1]),'cancel lost')
    assert cancelled['state']=='CANCELLED' and not cancelled['canPay'] and stock('TEST-A01')==before
    assert sale_lines(cancelled['orderNo'])=='1\t1\t1' and count_sale(cancelled['orderNo'])==1

    before=stock('TEST-A01');fault.write_text('HOLD_CREATE')
    q=quote(2,[{'skuId':a,'boxes':1}])
    with ThreadPoolExecutor(max_workers=1) as pool:
        pending=pool.submit(submit,2,q,'cancel-race-000001')
        race_no=''
        for _ in range(160):
            race_no=query("SELECT o.order_no FROM cocoflash_purchase_order o JOIN cocoflash_order_intent i ON i.order_no=o.order_no WHERE i.submission_key='cancel-race-000001' AND o.send_started=1")
            if race_no: break
            time.sleep(.025)
        assert race_no and count_sale(race_no)==0
        during=ok(call('/app-api/order/cocoflash/cancel','POST',{'orderNo':race_no},users[2]),'cancel racing send')
        assert during['state']=='CANCELLED' and not during['canPay']
        fault.write_text('OK')
        finished=pending.result(timeout=10)
    assert finished['state']=='CANCELLED' and finished['paymentDeadline'] is None
    assert count_sale(race_no)==0 and stock('TEST-A01')==before
    assert query("SELECT blocked FROM cocoflash_mock_sale_barrier WHERE order_no='"+race_no+"'")== '1'

    fault.write_text('READ_UNAVAILABLE');q=quote(2,[{'skuId':a,'boxes':1}]);unknown=submit(2,q,'cancel-before-0001')
    assert unknown['state']=='LOCK_UNKNOWN' and count_sale(unknown['orderNo'])==0
    cancelled=ok(call('/app-api/order/cocoflash/cancel','POST',{'orderNo':unknown['orderNo']},users[2]),'cancel before send')
    assert cancelled['state']=='CANCELLED' and count_sale(cancelled['orderNo'])==0
    fault.write_text('OK');assert detail(2,cancelled['orderNo'])['state']=='CANCELLED'

    fault.write_text('HOLD_CREATE');q=quote(2,[{'skuId':a,'boxes':1}])
    timeout_order=submit(2,q,'timeout-cancel-0001')
    assert timeout_order['state']=='LOCK_UNKNOWN' and count_sale(timeout_order['orderNo'])==0
    fault.write_text('READ_UNAVAILABLE')
    uncertain=ok(call('/app-api/order/cocoflash/cancel','POST',{'orderNo':timeout_order['orderNo']},users[2]),'cancel timeout')
    assert uncertain['state']=='CANCEL_REQUESTED' and not uncertain['canPay']
    assert detail(2,timeout_order['orderNo'])['state']=='CANCEL_REQUESTED'
    assert submit(2,q,'timeout-cancel-0001')['state']=='CANCEL_REQUESTED'
    fault.write_text('OK')
    recovered=detail(2,timeout_order['orderNo'])
    assert recovered['state']=='CANCELLED' and count_sale(timeout_order['orderNo'])==0
    assert submit(2,q,'timeout-cancel-0001')['state']=='CANCELLED'
    assert query("SELECT blocked FROM cocoflash_mock_sale_barrier WHERE order_no='"+timeout_order['orderNo']+"'")=='1'

    q=quote(0,[{'skuId':a,'boxes':1}]);product=ok(call('/admin-api/product/cocoflash/detail?id='+str(products['TEST-A']['id']),token=admin),'product')
    prices=[{'skuId':item['id'],**item['prices']} for item in product['skus']]
    original=next(item['retailFen'] for item in prices if item['skuId']==a)
    next(item for item in prices if item['skuId']==a)['retailFen']=original+1
    edit={'id':product['id'],'version':product['version'],'displayName':product['displayName'],'description':product['description'],
          'image':product['image'],'category':product['category'],'sort':product['sort'],'registration':product['registration'],'prices':prices}
    changed=ok(call('/admin-api/product/cocoflash/presentation','PUT',edit,admin),'change price')
    stale=submit(0,q,'stale-intent-0001');assert stale=={'code':'QUOTE_CHANGED_BEFORE_ORDER','orderCreated':False}
    assert submit(0,q,'stale-intent-0001')==stale
    edit['version']=changed['version'];next(item for item in prices if item['skuId']==a)['retailFen']=original
    ok(call('/admin-api/product/cocoflash/presentation','PUT',edit,admin),'restore price')
    assert submit(0,q,'stale-intent-0001')==stale
    assert submit(0,q,'stale-intent-new-key')==stale
    for role, mobile, boxes in [('STORE',os.environ['QUOTE_MOBILE_2'],1),('WHOLESALE',os.environ['QUOTE_MOBILE_1'],12)]:
        member=login('/app-api/member/auth/login',{'mobile':mobile,'password':password})
        address=ok(call('/app-api/address/list?page=1&limit=20',token=member),'role address')[0]['id']
        prepared=ok(call(quote_path,'POST',{'addressId':address,'lines':[{'skuId':a,'boxes':boxes}]},member),'role quote')
        assert prepared['snapshot']['role']==role and prepared['snapshot']['canSubmit']
        order=ok(call(submit_path,'POST',{'quoteId':prepared['quoteId'],'submissionKey':'role-order-'+role+'-01','retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},member),'role order')
        assert order['state']=='WAIT_PAY'
        order_no=order['orderNo'];assert re.fullmatch(r'[1-9][0-9]{0,18}',order_no)
        saved=query("SELECT buyer_role,buyer_subject IS NOT NULL,amount_fen FROM cocoflash_mock_sale WHERE order_no='"+order_no+"'").split('\t')
        assert saved==[role,'1',str(prepared['snapshot']['totalFen'])]
        line=query("SELECT unit_fen,requested_boxes,locked_boxes FROM cocoflash_mock_sale_line WHERE order_no='"+order_no+"'").split('\t')
        assert line==[str(prepared['snapshot']['lines'][0]['unitFen']),str(boxes),str(boxes)]
    # A contradictory late vendor read cannot release an order with an existing payment window.
    before=stock('TEST-A01')
    query("UPDATE cocoflash_purchase_order SET state='LOCK_UNKNOWN' WHERE order_no='"+no+"'")
    query("UPDATE cocoflash_mock_sale SET state='PARTIAL' WHERE order_no='"+no+"'")
    try:
        held=detail(0,no)
        assert held['state']=='LOCK_UNKNOWN' and held['paymentDeadline'] is not None and not held['canPay']
        assert stock('TEST-A01')==before and sale_lines(no)=='1\t2\t0'
        held=ok(call('/app-api/order/cocoflash/cancel','POST',{'orderNo':no},users[0]),'contradictory hold')
        assert held['state']=='CANCEL_PENDING_PAYMENT_CHECK' and stock('TEST-A01')==before
    finally:
        query("UPDATE cocoflash_mock_sale SET state='LOCKED' WHERE order_no='"+no+"'")
    # Two different initial keys for an unused confirmation serialize to one original.
    before=stock('TEST-A01');fresh=quote(0,[{'skuId':a,'boxes':1}])
    with ThreadPoolExecutor(max_workers=2) as pool:
        racing=list(pool.map(lambda key:submit(0,fresh,key),('fresh-race-intent-1','fresh-race-intent-2')))
    assert racing[0]['orderNo']==racing[1]['orderNo'] and count_sale(racing[0]['orderNo'])==1
    assert stock('TEST-A01')==before-1
    # A new quote represents a new intentional purchase.
    another=quote(0,[{'skuId':a,'boxes':1}]);later=submit(0,another,'new-quote-intent-1')
    assert later['orderNo']!=racing[0]['orderNo'] and stock('TEST-A01')==before-2
    print('Order HTTP: original key, complete lock, shortage release, last box, lost response, cancellation, frozen tier and stale intent passed')
finally:
    fault.write_text('OK')
