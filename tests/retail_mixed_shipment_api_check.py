#!/usr/bin/env python3
"""Exercise ordinary original-line returns using only isolated merchant and ERP facts."""
import json
import os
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


path='/app-api/order/cocoflash/after-sales/'
serial=0
def order(boxes=3,age=120,source=True,stock=True):
    global serial
    serial+=1
    q=ok(call('/app-api/order/cocoflash/quote','POST',{'addressId':address,'lines':[{'skuId':sku,'boxes':boxes}]},member),'quote')
    o=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':q['quoteId'],'submissionKey':'mixed-rule-order-'+str(serial),'retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},member),'order')
    p=ok(call('/app-api/order/cocoflash/payment/prepare','POST',{'orderNo':o['orderNo']},member),'prepare')
    paid=ok(call('/app-api/order/cocoflash/payment/mock-confirm','POST',{'orderNo':o['orderNo'],'requestId':p['requestId']},member),'pay')
    assert paid['state']=='PAID_WAIT_WAREHOUSE'
    no=o['orderNo']; h=paid['handoffNo']
    query("UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(NOW(3), INTERVAL %d SECOND) WHERE order_no='%s'"%(age,no))
    if source:
        query("INSERT INTO cocoflash_mock_shipment_job VALUES ('%s','%s',1)"%(no,h))
        query("INSERT INTO cocoflash_mock_retail_source(order_no,line_id,erp_instance,erp_sku_id,handoff_no,boxes,in_stock,resellable,read_complete,stop_available) SELECT order_no,order_line_id,erp_instance,erp_sku_id,'%s',requested_boxes,1,%d,1,1 FROM cocoflash_mock_sale_line WHERE order_no='%s'"%(h,1 if stock else 0,no))
    return o,paid
def apply(o,key,boxes):
    body={'orderNo':o['orderNo'],'requestKey':key,'requestedRemedy':'REFUND_ONLY','reasonCode':'PERSONAL','details':'local cancellation','lines':[{'lineId':o['lines'][0]['lineId'],'boxes':boxes}]}
    return ok(call(path+'apply','POST',body,member),'application')
def refresh(a):return ok(call(path+'refresh','POST',{'afterSaleNo':a['afterSaleNo']},member),'refresh')
def wait_auto(case,state):
    deadline=time.monotonic()+25
    while time.monotonic()<deadline:
        result=refresh(case)
        if result['state']==state: return result
        time.sleep(.2)
    raise AssertionError('automatic recovery did not reach '+state+'; last='+str(result.get('state')))

def count(table,no):return int(query("SELECT COUNT(*) FROM %s WHERE after_sale_no='%s'"%(table,no)))

# The source fixture provides both lines and all shipment facts for the same original.
product_b=next(p for p in page['list'] if p['sourceCode']=='TEST-B')
sku_b=next(v['id'] for v in product_b['skus'] if v['erpSkuCode']=='TEST-B01')
query("UPDATE cocoflash_mock_inventory SET available_boxes=100 WHERE erp_instance='local-synthetic' AND erp_sku_id IN ('TEST-A01','TEST-B01')")
q=ok(call('/app-api/order/cocoflash/quote','POST',{'addressId':address,'lines':[{'skuId':sku,'boxes':1},{'skuId':sku_b,'boxes':1}]},member),'two-line quote')
o=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':q['quoteId'],'submissionKey':'mixed-retail-original','retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},member),'two-line submit')
p=ok(call('/app-api/order/cocoflash/payment/prepare','POST',{'orderNo':o['orderNo']},member),'two-line payment')
paid=ok(call('/app-api/order/cocoflash/payment/mock-confirm','POST',{'orderNo':o['orderNo'],'requestId':p['requestId']},member),'two-line paid')
no=o['orderNo']; h=paid['handoffNo'];la=next(x for x in o['lines'] if x['skuId']==sku);lb=next(x for x in o['lines'] if x['skuId']==sku_b)
query("INSERT INTO cocoflash_mock_shipment_job VALUES ('%s','%s',1)"%(no,h))
query("INSERT INTO cocoflash_mock_retail_source(order_no,line_id,erp_instance,erp_sku_id,handoff_no,boxes,in_stock,resellable,read_complete,stop_available) SELECT order_no,order_line_id,erp_instance,erp_sku_id,'%s',requested_boxes,1,1,1,1 FROM cocoflash_mock_sale_line WHERE order_no='%s'"%(h,no))
pid='mixed-lines-'+no
query("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at) VALUES ('%s','%s','%s','mock','mixed-%s',NOW(3),NOW(3))"%(pid,no,h,no))
query("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) VALUES ('%s','%s','local-synthetic','TEST-A01',1,'LOT-A')"%(pid,la['lineId']))
def available(code):return int(query("SELECT available_boxes FROM cocoflash_mock_inventory WHERE erp_instance='local-synthetic' AND erp_sku_id='%s'"%code))
before_a,before_b=available('TEST-A01'),available('TEST-B01')
query("UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(NOW(3),INTERVAL 30 SECOND) WHERE order_no='%s'"%no)
body={'orderNo':no,'requestKey':'mixed-line-refund-1','requestedRemedy':'REFUND_ONLY','reasonCode':'PERSONAL','details':'mixed','lines':[{'lineId':lb['lineId'],'boxes':1}]}
a=ok(call(path+'apply','POST',body,member),'mixed line application')
age=float(query("SELECT TIMESTAMPDIFF(MICROSECOND,h.accepted_at,a.created_at)/1000000 FROM cocoflash_after_sale a JOIN cocoflash_mock_handoff h ON h.order_no=a.order_no WHERE a.after_sale_no='%s'"%a['afterSaleNo']))
assert 30<=age<=60, 'first-minute fixture outside window'
r=wait_auto(a,'REFUNDED');assert r['state']=='REFUNDED' and r['refund']['amountFen']==lb['unitFen']
assert r['fulfilmentActions']==[{'lineId':lb['lineId'],'boxes':1,'outcome':'STOPPED_RELEASED'}]
assert available('TEST-A01')==before_a and available('TEST-B01')==before_b+1
assert query("SELECT released_boxes FROM cocoflash_mock_sale_line WHERE order_no='%s' AND order_line_id='%s'"%(no,la['lineId']))=='0'
assert refresh(a)['state']=='REFUNDED' and available('TEST-B01')==before_b+1
# If shipped and not shipped boxes share one original line, absent a specific
# physical selection their identities cannot be inferred; keep funds and stock held.
x,p=order(boxes=2,age=0);xn=x['orderNo'];xl=x['lines'][0]['lineId'];xp='mixed-one-'+xn
query("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at) VALUES ('%s','%s','%s','mock','mixedone-%s',NOW(3),NOW(3))"%(xp,xn,p['handoffNo'],xn))
query("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) SELECT '%s',order_line_id,erp_instance,erp_sku_id,1,'LOT-A' FROM cocoflash_mock_sale_line WHERE order_no='%s'"%(xp,xn))
before=available('TEST-A01')
query("UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(NOW(3),INTERVAL 30 SECOND) WHERE order_no='%s'"%xn)
c=apply(x,'mixed-one-line-01',1)
age=float(query("SELECT TIMESTAMPDIFF(MICROSECOND,h.accepted_at,a.created_at)/1000000 FROM cocoflash_after_sale a JOIN cocoflash_mock_handoff h ON h.order_no=a.order_no WHERE a.after_sale_no='%s'"%c['afterSaleNo']))
assert 30<=age<=60, 'first-minute fixture outside window'
for _ in range(2):
 held=refresh(c);assert held['state']=='AUTO_STOP_PENDING' and held['refund'] is None and not held['fulfilmentActions']
 assert available('TEST-A01')==before
 assert query("SELECT released_boxes FROM cocoflash_mock_sale_line WHERE order_no='%s'"%xn)=='0'
print('Mixed retail shipment: distinct original lines stopped accurately; ambiguous same-line goods remain held')
