#!/usr/bin/env python3
"""Exercise original-order payment against the explicitly isolated local merchant."""
import json
import os
import re
import subprocess
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.request import Request, urlopen
from urllib.error import HTTPError
from urllib.parse import urlparse

base = os.environ['BUYER_API_URL'].rstrip('/')
database = os.environ['BUYER_API_DATABASE']
fault = Path(os.environ['PAYMENT_FAULT_CONTROL']).resolve()
if urlparse(base).hostname != '127.0.0.1' or not database.startswith('buyer_pay_') or fault.name != 'payment-fault.txt':
    raise SystemExit('Expected an isolated loopback payment store and fault file')

def call(path, method='GET', body=None, token=None):
    headers={'tenant-id':'1','Content-Type':'application/json'}
    if token: headers['Authorization']='Bearer '+token
    request=Request(base+path,data=None if body is None else json.dumps(body).encode(),method=method,headers=headers)
    try:
        with urlopen(request,timeout=25) as response: return json.load(response)
    except HTTPError as response:
        try: return json.load(response)
        except ValueError: return {'code':response.code}

def ok(value,stage):
    if value.get('code')!=0: raise AssertionError(stage+' failed with code '+str(value.get('code')))
    return value['data']

def query(statement):
    cmd=[os.environ['ORDER_MYSQL_BIN'],'--defaults-file='+os.environ['ORDER_MYSQL_DEFAULTS'],'--no-login-paths',
         '--protocol=TCP','--host=127.0.0.1','--port='+os.environ['ORDER_MYSQL_PORT'],'--batch','--skip-column-names',database]
    result=subprocess.run(cmd,input=statement,text=True,capture_output=True)
    if result.returncode: raise AssertionError('Isolated payment database query failed')
    return result.stdout.strip()

def login(path, data): return ok(call(path,'POST',data),'login')['accessToken']
password=os.environ['BUYER_API_PASSWORD']
admin=login('/admin-api/system/auth/login',{'username':'admin','password':password})
member=login('/app-api/member/auth/login',{'mobile':os.environ['ORDER_MOBILE_1'],'password':password})
other=login('/app-api/member/auth/login',{'mobile':os.environ['ORDER_MOBILE_2'],'password':password})
address=ok(call('/app-api/address/list?page=1&limit=50',token=member),'address')[0]['id']
page=ok(call('/admin-api/product/cocoflash/page?pageNo=1&pageSize=100',token=admin),'products')
product=next(p for p in page['list'] if p['sourceCode']=='TEST-A')
sku=next(s['id'] for s in product['skus'] if s['erpSkuCode']=='TEST-A01')
query("UPDATE cocoflash_mock_inventory SET available_boxes=100 WHERE erp_instance='local-synthetic' AND erp_sku_id='TEST-A01'")

def new_order(label):
    q=ok(call('/app-api/order/cocoflash/quote','POST',{'addressId':address,'lines':[{'skuId':sku,'boxes':1}]},member),'quote')
    assert q['snapshot']['canSubmit'], 'fixture must be buyable'
    order=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':q['quoteId'],'submissionKey':'payment-check-'+label,'retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},member),'submit')
    assert isinstance(order['orderNo'],str) and re.fullmatch(r'[1-9][0-9]{0,18}',order['orderNo']), 'new order number must be a native decimal string'
    assert order['state']=='WAIT_PAY' and order['canPay']
    return order

def prepare(order): return ok(call('/app-api/order/cocoflash/payment/prepare','POST',{'orderNo':order['orderNo']},member),'prepare')
def refresh(order): return ok(call('/app-api/order/cocoflash/payment/refresh','POST',{'orderNo':order['orderNo']},member),'refresh')
def confirm(order,p): return ok(call('/app-api/order/cocoflash/payment/mock-confirm','POST',{'orderNo':order['orderNo'],'requestId':p['requestId']},member),'confirm')
def facts(no):
    assert isinstance(no,str) and re.fullmatch(r'[1-9][0-9]{0,18}',no), 'payment facts require the new native decimal order number'
    return query("SELECT (SELECT COUNT(*) FROM cocoflash_mock_wechat_trade WHERE order_no='"+no+"'),(SELECT COUNT(*) FROM cocoflash_payment_receipt WHERE order_no='"+no+"'),(SELECT COUNT(*) FROM cocoflash_mock_handoff WHERE order_no='"+no+"'),(SELECT COUNT(*) FROM cocoflash_mock_refund WHERE order_no='"+no+"'),(SELECT COUNT(*) FROM cocoflash_mock_sale WHERE order_no='"+no+"')")

try:
    fault.write_text('OK')
    order=new_order('normal0001');p=prepare(order);p2=prepare(order)
    assert p['requestId']==p2['requestId'] and p['mode']=='LOCAL_SIMULATOR' and p['amountFen']==order['snapshot']['totalFen']
    assert abs(p['serverNow']-int(time.time()*1000))<30000 and p['paymentDeadline']>p['serverNow']
    assert call('/app-api/order/cocoflash/payment/mock-confirm','POST',{'orderNo':order['orderNo'],'requestId':p['requestId']},other).get('code')!=0
    with ThreadPoolExecutor(max_workers=2) as pool:
        results=list(pool.map(lambda _:confirm(order,p),range(2)))
    assert all(x['state']=='PAID_WAIT_WAREHOUSE' for x in results) and facts(order['orderNo'])=='1\t1\t1\t0\t1'
    readback=refresh(order); assert readback['paidAt'] and readback['handoffNo'] and readback['warehouseAcceptedAt'] and facts(order['orderNo'])=='1\t1\t1\t0\t1'

    # A separately accepted warehouse job cannot silently release its locked sale.
    order=new_order('warehouse01');p=prepare(order);assert confirm(order,p)['state']=='PAID_WAIT_WAREHOUSE'
    no=order['orderNo'];query("UPDATE cocoflash_purchase_order SET state='REFUND_PENDING' WHERE order_no='"+no+"'")
    pending=refresh(order);assert pending['state']=='REFUND_PENDING' and pending['refundState']=='SUCCESS' and pending['inventoryReleaseState']=='LOCKED'
    assert pending['handoffNo'] and facts(no)=='1\t1\t1\t1\t1'

    fault.write_text('AFTER_MERCHANT_COMMIT');order=new_order('merchant01');p=prepare(order)
    pending=call('/app-api/order/cocoflash/payment/mock-confirm','POST',{'orderNo':order['orderNo'],'requestId':p['requestId']},member)
    assert pending.get('code')!=0 and facts(order['orderNo'])=='1\t0\t0\t0\t1'
    assert query("SELECT state FROM cocoflash_mock_wechat_trade WHERE order_no='"+order['orderNo']+"'")=='SUCCESS'
    fault.write_text('OK');assert refresh(order)['state']=='PAID_WAIT_WAREHOUSE' and facts(order['orderNo'])=='1\t1\t1\t0\t1'

    fault.write_text('AFTER_RECEIPT_COMMIT');order=new_order('receipt001');p=prepare(order);paid=confirm(order,p)
    assert paid['state']=='PAID_PENDING_HANDOFF' and facts(order['orderNo'])=='1\t1\t0\t0\t1'
    fault.write_text('OK');assert refresh(order)['state']=='PAID_WAIT_WAREHOUSE' and facts(order['orderNo'])=='1\t1\t1\t0\t1'

    order=new_order('handoff001');p=prepare(order);order_fault=Path(os.environ['ORDER_FAULT_CONTROL']);order_fault.write_text('READ_UNAVAILABLE');paid=confirm(order,p)
    assert paid['state']=='PAID_PENDING_HANDOFF' and paid['paidAt'] and facts(order['orderNo'])=='1\t1\t0\t0\t1'
    order_fault.write_text('OK');assert refresh(order)['state']=='PAID_WAIT_WAREHOUSE' and facts(order['orderNo'])=='1\t1\t1\t0\t1'

    order=new_order('queryhold01');p=prepare(order);fault.write_text('PAYMENT_READ_UNAVAILABLE')
    held=refresh(order);assert held['state']=='PAYMENT_CHECK_PENDING' and not held['canPay']
    assert call('/app-api/order/cocoflash/payment/prepare','POST',{'orderNo':order['orderNo']},member).get('code')!=0
    fault.write_text('OK');assert refresh(order)['state']=='WAIT_PAY'
    assert confirm(order,p)['state']=='PAID_WAIT_WAREHOUSE'

    order=new_order('cancel0001');p=prepare(order);fault.write_text('PAYMENT_READ_UNAVAILABLE')
    held=ok(call('/app-api/order/cocoflash/cancel','POST',{'orderNo':order['orderNo']},member),'cancel')
    assert held['state']=='CANCEL_PENDING_PAYMENT_CHECK' and not held['canPay']
    fault.write_text('OK');assert refresh(order)['state']=='CANCELLED'
    assert call('/app-api/order/cocoflash/payment/mock-confirm','POST',{'orderNo':order['orderNo'],'requestId':p['requestId']},member).get('code')!=0
    body={'orderNo':order['orderNo'],'restoreKey':'payment-restore-0001'}
    first=ok(call('/app-api/order/cocoflash/restore-cart','POST',body,member),'restore')
    assert first['code']=='RESTORED' and len(first['lines'])==1 and ok(call('/app-api/order/cocoflash/restore-cart','POST',body,member),'restore again')==first
    body['restoreKey']='payment-restore-0002';second=ok(call('/app-api/order/cocoflash/restore-cart','POST',body,member),'other device')
    assert second['code']=='ALREADY_RESTORED' and not second['lines']

    order=new_order('late000001');p=prepare(order);no=order['orderNo']
    query("UPDATE cocoflash_mock_wechat_trade t JOIN cocoflash_purchase_order o ON o.order_no=t.order_no SET t.state='SUCCESS',t.transaction_id=REPLACE(UUID(),'-',''),t.paid_at=o.payment_deadline WHERE t.order_no='"+no+"'")
    order_fault=Path(os.environ['ORDER_FAULT_CONTROL']);order_fault.write_text('READ_UNAVAILABLE')
    pending=refresh(order);assert pending['state']=='REFUND_PENDING' and pending['refundState']=='SUCCESS' and pending['inventoryReleaseState']=='LOCKED'
    assert facts(no)=='1\t1\t0\t1\t1'
    order_fault.write_text('OK');late=refresh(order);assert late['state']=='REFUNDED' and late['refundState']=='SUCCESS' and late['inventoryReleaseState']=='RELEASED'
    assert refresh(order)['state']=='REFUNDED' and facts(no)=='1\t1\t0\t1\t1'

    order=new_order('amount0001');p=prepare(order);no=order['orderNo']
    query("UPDATE cocoflash_mock_wechat_trade SET state='SUCCESS',transaction_id=REPLACE(UUID(),'-',''),paid_at=NOW(3),amount_fen=amount_fen+1 WHERE order_no='"+no+"'")
    assert refresh(order)['state']=='PAYMENT_REVIEW' and facts(no)=='1\t0\t0\t0\t1'
    # A timely payment, delivered to the mall after expiry, is still timely.
    order=new_order('notice0001');p=prepare(order);no=order['orderNo']
    query("UPDATE cocoflash_mock_wechat_trade t JOIN cocoflash_purchase_order o ON o.order_no=t.order_no SET t.state='SUCCESS',t.transaction_id=REPLACE(UUID(),'-',''),t.paid_at=DATE_SUB(o.payment_deadline,INTERVAL 1 SECOND) WHERE t.order_no='"+no+"'")
    query("UPDATE cocoflash_purchase_order SET payment_deadline=DATE_SUB(NOW(3),INTERVAL 1 SECOND) WHERE order_no='"+no+"'")
    query("UPDATE cocoflash_mock_wechat_trade t JOIN cocoflash_purchase_order o ON o.order_no=t.order_no SET t.paid_at=DATE_SUB(o.payment_deadline,INTERVAL 1 SECOND) WHERE t.order_no='"+no+"'")
    assert refresh(order)['state']=='PAID_WAIT_WAREHOUSE' and facts(no)=='1\t1\t1\t0\t1'

    # A wholesale/store subject that expires after actual payment remains held for staff.
    store=login('/app-api/member/auth/login',{'mobile':os.environ['QUOTE_MOBILE_2'],'password':password})
    store_address=ok(call('/app-api/address/list?page=1&limit=20',token=store),'store address')[0]['id']
    q=ok(call('/app-api/order/cocoflash/quote','POST',{'addressId':store_address,'lines':[{'skuId':sku,'boxes':1}]},store),'store quote')
    assert q['snapshot']['role']=='STORE' and q['snapshot']['canSubmit']
    order=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':q['quoteId'],'submissionKey':'payment-store-hold-1','retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},store),'store order')
    no=order['orderNo'];p=ok(call('/app-api/order/cocoflash/payment/prepare','POST',{'orderNo':no},store),'store payment')
    fault.write_text('PAYMENT_READ_UNAVAILABLE')
    assert ok(call('/app-api/order/cocoflash/payment/mock-confirm','POST',{'orderNo':no,'requestId':p['requestId']},store),'merchant payment')['state']=='PAYMENT_CHECK_PENDING'
    subject=q['snapshot']['subjectId'];assert len(subject)==32 and all(c in '0123456789abcdef' for c in subject)
    original=query("SELECT DATE_FORMAT(valid_until,'%Y-%m-%d') FROM cocoflash_buyer_subject WHERE id='"+subject+"'")
    query("UPDATE cocoflash_buyer_subject SET valid_until=DATE_SUB(CURRENT_DATE,INTERVAL 1 DAY) WHERE id='"+subject+"'")
    fault.write_text('OK')
    try:
        held=ok(call('/app-api/order/cocoflash/payment/refresh','POST',{'orderNo':no},store),'held payment')
        assert held['state']=='QUALIFICATION_HOLD' and facts(no)=='1\t1\t0\t0\t1'
        denied=call('/admin-api/order/cocoflash/payment/qualification-review','POST',{'orderNo':no,'decision':'ALLOW','reason':'fixture check'},admin)
        assert denied.get('code')!=0
        query("UPDATE cocoflash_buyer_subject SET valid_until='"+original+"' WHERE id='"+subject+"'")
        assert ok(call('/app-api/order/cocoflash/payment/refresh','POST',{'orderNo':no},store),'manual review hold')['state']=='QUALIFICATION_HOLD'
        review=ok(call('/admin-api/order/cocoflash/payment/qualification-review','POST',{'orderNo':no,'decision':'ALLOW','reason':'fixture verified'},admin),'staff review')
        assert review['state']=='PAID_PENDING_HANDOFF'
        assert ok(call('/app-api/order/cocoflash/payment/refresh','POST',{'orderNo':no},store),'hold recovery')['state']=='PAID_WAIT_WAREHOUSE'
        assert facts(no)=='1\t1\t1\t0\t1'
    finally:
        query("UPDATE cocoflash_buyer_subject SET valid_until='"+original+"' WHERE id='"+subject+"'")
    # A procurement order loses its payment entry as soon as eligibility expires.
    q=ok(call('/app-api/order/cocoflash/quote','POST',{'addressId':store_address,'lines':[{'skuId':sku,'boxes':1}]},store),'unpaid store quote')
    order=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':q['quoteId'],'submissionKey':'payment-store-expired','retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},store),'unpaid store order')
    no=order['orderNo'];assert q['snapshot']['subjectId']==subject
    query("UPDATE cocoflash_buyer_subject SET valid_until=DATE_SUB(CURRENT_DATE,INTERVAL 1 DAY) WHERE id='"+subject+"'")
    fault.write_text('PAYMENT_READ_UNAVAILABLE')
    try:
        held=ok(call('/app-api/order/cocoflash/detail?orderNo='+no,token=store),'expired unpaid order')
        assert held['state']=='PAYMENT_CHECK_PENDING' and not held['canPay']
        assert call('/app-api/order/cocoflash/payment/prepare','POST',{'orderNo':no},store).get('code')!=0
        fault.write_text('OK');closed=ok(call('/app-api/order/cocoflash/payment/refresh','POST',{'orderNo':no},store),'expired closure')
        assert closed['state']=='CANCELLED' and closed['inventoryReleaseState']=='RELEASED'
    finally:
        query("UPDATE cocoflash_buyer_subject SET valid_until='"+original+"' WHERE id='"+subject+"'")
        fault.write_text('OK')

    # An unfulfillable paid qualification hold retains the full original refund and release.
    q=ok(call('/app-api/order/cocoflash/quote','POST',{'addressId':store_address,'lines':[{'skuId':sku,'boxes':1}]},store),'refund store quote')
    order=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':q['quoteId'],'submissionKey':'payment-store-refund','retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},store),'refund store order')
    no=order['orderNo'];p=ok(call('/app-api/order/cocoflash/payment/prepare','POST',{'orderNo':no},store),'refund store payment')
    fault.write_text('PAYMENT_READ_UNAVAILABLE');ok(call('/app-api/order/cocoflash/payment/mock-confirm','POST',{'orderNo':no,'requestId':p['requestId']},store),'refund merchant payment')
    query("UPDATE cocoflash_buyer_subject SET valid_until=DATE_SUB(CURRENT_DATE,INTERVAL 1 DAY) WHERE id='"+subject+"'")
    fault.write_text('OK')
    try:
        assert ok(call('/app-api/order/cocoflash/payment/refresh','POST',{'orderNo':no},store),'refund qualification hold')['state']=='QUALIFICATION_HOLD'
        decision=ok(call('/admin-api/order/cocoflash/payment/qualification-review','POST',{'orderNo':no,'decision':'CANNOT_FULFILL','reason':'fixture cannot fulfil'},admin),'refund decision')
        assert decision['state']=='REFUND_PENDING'
        final=ok(call('/app-api/order/cocoflash/payment/refresh','POST',{'orderNo':no},store),'full refund')
        assert final['state']=='REFUNDED' and final['refundState']=='SUCCESS' and final['inventoryReleaseState']=='RELEASED' and facts(no)=='1\t1\t0\t1\t1'
        assert ok(call('/app-api/order/cocoflash/payment/refresh','POST',{'orderNo':no},store),'repeated full refund')['state']=='REFUNDED' and facts(no)=='1\t1\t0\t1\t1'
    finally:
        query("UPDATE cocoflash_buyer_subject SET valid_until='"+original+"' WHERE id='"+subject+"'")
        fault.write_text('OK')
    print('Local payment HTTP: receipt commits, duplicate, handoff recovery, close, cart claim, deadline, hold and mismatch passed')
finally:
    fault.write_text('OK')
    Path(os.environ['ORDER_FAULT_CONTROL']).write_text('OK')
