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

accepted_refund_versions={}
def call(path, method='GET', body=None, token=None):
    is_refund=path.endswith('/after-sales/refund') and method=='POST' and body is not None
    if is_refund and 'decisionVersion' not in body and token:
        case=body.get('afterSaleNo')
        version=accepted_refund_versions.get(case)
        if version is None:
            lookup=call('/admin-api/order/cocoflash/after-sales/detail?afterSaleNo='+str(case),token=token)
            if lookup.get('code')==0: version=lookup['data']['decision']['version']
        if version is not None: body={**body,'decisionVersion':version}
    headers={'tenant-id':'1','Content-Type':'application/json'}
    if token: headers['Authorization']='Bearer '+token
    request=Request(base+path,data=None if body is None else json.dumps(body).encode(),method=method,headers=headers)
    try:
        with urlopen(request,timeout=25) as response: result=json.load(response)
    except HTTPError as response:
        try: result=json.load(response)
        except ValueError: result={'code':response.code}
    if is_refund and result.get('code')==0 and body.get('decisionVersion'):
        accepted_refund_versions.setdefault(body.get('afterSaleNo'),body['decisionVersion'])
    return result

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
STAFF='/admin-api/order/cocoflash/after-sales/'
def staff(action,body):return ok(call(STAFF+action,'POST',body,admin),'staff '+action)
def case_order(case):return query("SELECT order_no FROM cocoflash_after_sale WHERE after_sale_no='"+case+"'")
def review(case,kind,amount,reason='local decision'):
 return staff('review',{'orderNo':case_order(case),'afterSaleNo':case,'decision':kind,'reason':reason,'approvedFen':amount,'returnAddress':'local return instructions' if kind=='RETURN_REFUND' else ''})
def issue(case,amount,receipt_id=None):
 body={'orderNo':case_order(case),'afterSaleNo':case,'approvedFen':amount}
 if receipt_id is not None: body['receiptEventId']=receipt_id
 return staff('refund',body)
def staff_refresh(case):return staff('refresh',{'orderNo':case_order(case),'afterSaleNo':case})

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
    o=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':q['quoteId'],'submissionKey':'combined-rule-order-'+str(serial),'retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},member),'order')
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

# One original has an automatic one-box refund and a later ordinary two-box return.
o,paid=order(age=0);no=o['orderNo'];line=o['lines'][0]['lineId'];unit=o['lines'][0]['unitFen']
query("UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(NOW(3),INTERVAL 30 SECOND) WHERE order_no='%s'"%no)
a=apply(o,'combined-priority-01',1);assert a['state']=='AUTO_STOP_PENDING'
age=float(query("SELECT TIMESTAMPDIFF(MICROSECOND,h.accepted_at,a.created_at)/1000000 FROM cocoflash_after_sale a JOIN cocoflash_mock_handoff h ON h.order_no=a.order_no WHERE a.after_sale_no='%s'"%a['afterSaleNo']))
assert 30<=age<=60, 'combined priority application outside window'
assert wait_auto(a,'REFUNDED')['state']=='REFUNDED'
assert query("SELECT released_boxes FROM cocoflash_mock_sale_line WHERE order_no='%s'"%no)=='1'
query("UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(NOW(3),INTERVAL 120 SECOND) WHERE order_no='%s'"%no)
pid='combined-'+no
query("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at,signed_at) VALUES ('%s','%s','%s','mock','combined-%s',NOW(3),NOW(3),NOW(3))"%(pid,no,paid['handoffNo'],no))
query("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) SELECT '%s',order_line_id,erp_instance,erp_sku_id,2,'COMBINEDLOT' FROM cocoflash_mock_sale_line WHERE order_no='%s'"%(pid,no))
body={'orderNo':no,'requestKey':'combined-ordinary-01','requestedRemedy':'RETURN_REFUND','reasonCode':'QUALITY','details':'combined','lines':[{'lineId':line,'parcelId':pid,'boxes':2}]}
b=ok(call(path+'apply','POST',body,member),'ordinary return');bid=b['afterSaleNo'];assert b['state']=='WAIT_STAFF'
assert ok(call(path+'apply','POST',body,member),'replay')['afterSaleNo']==bid
assert call(path+'apply','POST',{**body,'requestKey':'combined-over-limit','lines':[{'lineId':line,'parcelId':pid,'boxes':1}]},member).get('code')!=0
review(bid,'RETURN_REFUND',2*unit)
assert refresh(b)['state']=='WAIT_RETURN' and not refresh(b)['refund']
query("INSERT INTO cocoflash_mock_return_receipt_item(after_sale_no,line_id,parcel_id,erp_instance,erp_sku_id,boxes,lot,result) VALUES ('%s','%s','%s','local-synthetic','OTHER-SKU',2,'COMBINEDLOT','ACCEPTED')"%(bid,line,pid))
assert refresh(b)['state']=='WAIT_RETURN' and not refresh(b)['refund']
query("UPDATE cocoflash_mock_return_receipt_item SET erp_sku_id='TEST-A01',lot='WRONGLOT' WHERE after_sale_no='%s'"%bid)
assert refresh(b)['state']=='WAIT_RETURN' and not refresh(b)['refund']
query("UPDATE cocoflash_mock_return_receipt_item SET lot='COMBINEDLOT' WHERE after_sale_no='%s'"%bid)
assert staff_refresh(bid)['state']=='READY_REFUND'
completed=issue(bid,2*unit,ok(call(STAFF+'detail?afterSaleNo='+bid,token=admin),'staff detail')['activeReceiptEventId']);assert completed['state']=='REFUNDED' and completed['refund']['amountFen']==2*unit
assert refresh(b)['state']=='REFUNDED'
assert int(query("SELECT SUM(amount_fen) FROM cocoflash_mock_refund WHERE order_no='%s' AND state IN ('PENDING','SUCCESS')"%no))==3*unit
assert call(path+'apply','POST',{**body,'requestKey':'combined-no-boxes','lines':[{'lineId':line,'parcelId':pid,'boxes':1}]},member).get('code')!=0
print('Combined refunds: one automatic and two receipt-proven boxes, wrong SKU/lot and total cap passed')
