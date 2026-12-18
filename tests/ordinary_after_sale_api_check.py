#!/usr/bin/env python3
"""Exercise ordinary original-line returns using only isolated merchant and ERP facts."""
import json
import os
import subprocess
import time
from threading import Barrier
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

q=ok(call('/app-api/order/cocoflash/quote','POST',{'addressId':address,'lines':[{'skuId':sku,'boxes':3}]},member),'quote')
order=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':q['quoteId'],'submissionKey':'ordinary-returns-001','retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},member),'submit')
prepared=ok(call('/app-api/order/cocoflash/payment/prepare','POST',{'orderNo':order['orderNo']},member),'prepare')
paid=ok(call('/app-api/order/cocoflash/payment/mock-confirm','POST',{'orderNo':order['orderNo'],'requestId':prepared['requestId']},member),'pay')
assert paid['state']=='PAID_WAIT_WAREHOUSE'
query("UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(NOW(3), INTERVAL 120 SECOND) WHERE order_no='"+order['orderNo']+"'")
no=order['orderNo'];line=order['lines'][0]['lineId'];unit=order['lines'][0]['unitFen']
assert no.isdigit() or (len(no)==32 and all(c in '0123456789abcdef' for c in no))
assert len(line)==32 and all(c in '0123456789abcdef' for c in line)
path='/app-api/order/cocoflash/after-sales/'
parcel='ordinary-'+no
query("INSERT INTO cocoflash_mock_shipment_job(order_no,handoff_no,read_complete) VALUES ('"+no+"','"+paid['handoffNo']+"',1)")
query("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at,signed_at) VALUES ('"+parcel+"','"+no+"','"+paid['handoffNo']+"','TEST','TRACK"+no+"',DATE_SUB(NOW(),INTERVAL 2 DAY),DATE_SUB(NOW(),INTERVAL 1 DAY),NOW())")
query("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) VALUES ('"+parcel+"','"+line+"','local-synthetic','TEST-A01',3,'TESTLOT')")
def application(key,boxes,remedy='REFUND_ONLY'):
    return {'orderNo':no,'requestKey':key,'requestedRemedy':remedy,'reasonCode':'QUALITY','details':'local synthetic','lines':[{'lineId':line,'boxes':boxes}]}
def apply(body):return ok(call(path+'apply','POST',body,member),'apply')
def refresh(id):return ok(call(path+'refresh','POST',{'afterSaleNo':id},member),'refresh')
def decision(id,kind,amount,reason='local decision'):return review(id,kind,amount,reason)
def refund_count(id):return int(query("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE purpose='AFTER_SALE:"+id+"'"))
# A deterministic business rejection occupies its key, including concurrent replay.
invalid={**application('rejected-key-001',1),'reasonCode':'NOT_A_REASON'}
with ThreadPoolExecutor(max_workers=2) as pool:
    rejected=list(pool.map(lambda _:call(path+'apply','POST',invalid,member),range(2)))
assert all(v.get('code')==422 for v in rejected), 'same rejected request did not retain terminal 422'
assert call(path+'apply','POST',invalid,member).get('code')==422, 'rejected key did not replay 422'
assert call(path+'apply','POST',{**invalid,'reasonCode':'QUALITY'},member).get('code')==400, 'rejected key accepted different payload'
assert query("SELECT COUNT(*) FROM cocoflash_after_sale WHERE order_no='"+no+"' AND request_key='rejected-key-001'")=='0', 'rejected request created a case'
first=apply(application('decline-check-001',1));a=first['afterSaleNo']
assert apply(application('decline-check-001',1))['afterSaleNo']==a
assert call(path+'apply','POST',application('decline-check-001',2),member).get('code')==400, 'valid key accepted different payload'
assert call(path+'detail?afterSaleNo='+a,token=other).get('code')!=0
decision(a,'DECLINED',0,'not approved');assert refresh(a)['state']=='DECLINED'
available=ok(call(path+'overview?orderNo='+no,token=member),'available overview')
assert available['canApply'] is True and any(row['parcelId']=='' and row['selectable'] is True for row in available['remaining']), 'eligible retail cap unavailable'
query("INSERT INTO cocoflash_mock_refund(refund_no,order_no,purpose,transaction_id,amount_fen,state,completed_at) SELECT 'cccccccccccccccccccccccccccccccc',order_no,'CANCEL_FULL',transaction_id,amount_fen,'SUCCESS',NOW(3) FROM cocoflash_mock_wechat_trade WHERE order_no='"+no+"'")
try:
 assert ok(call(path+'overview?orderNo='+no,token=member),'refunded overview')['canApply'] is False, 'fully refunded order advertised as eligible'
finally:query("DELETE FROM cocoflash_mock_refund WHERE refund_no='cccccccccccccccccccccccccccccccc' AND order_no='"+no+"'")
second=apply(application('refund-check-001',1));b=second['afterSaleNo']
query("INSERT INTO cocoflash_mock_after_sale_decision(after_sale_no,decision,approved_fen,reason) VALUES ('"+b+"','REFUND_ONLY',"+str(unit)+",'obsolete fixture')")
assert refresh(b)['state']=='WAIT_STAFF' and refund_count(b)==0, 'fixture decision authorized refund'
assert call(STAFF+'refund','POST',{'orderNo':no,'afterSaleNo':b,'approvedFen':unit},member).get('code')!=0, 'member authorized staff refund'
decision(b,'REFUND_ONLY',unit)
assert refresh(b)['state']=='READY_REFUND' and refund_count(b)==0
staff_view=ok(call(STAFF+'detail?afterSaleNo='+b,token=admin),'decision staff')
member_view=ok(call(path+'detail?afterSaleNo='+b,token=member),'decision member')
queue=ok(call(STAFF+'page?page=1&pageSize=100&keyword='+b,token=admin),'decision queue')['list']
assert len(queue)==1 and queue[0]['decision']==staff_view['decision'], 'staff queue and detail decision diverged'
assert member_view['decision']['version']==staff_view['decision']['version'] and member_view['decision']['status']==staff_view['decision']['status'], 'customer and staff facts diverged'
assert 'REFUND' in staff_view['decision']['actions'] and 'REFUND' not in member_view['decision']['actions'], 'customer received staff authority'
assert ok(call(path+'overview?orderNo='+no,token=member),'overview')['cases'], 'overview omitted cases'
old_version=staff_view['decision']['version']
query("INSERT INTO cocoflash_mock_after_sale_receipt(after_sale_no,line_id,parcel_id,boxes,lot,result) VALUES ('"+b+"','"+line+"','','1','VERSIONLOT','ACCEPTED')")
new_version=ok(call(STAFF+'detail?afterSaleNo='+b,token=admin),'changed evidence')['decision']['version']
assert int(new_version)>int(old_version), 'changed evidence did not advance version'
query("DELETE FROM cocoflash_mock_after_sale_receipt WHERE after_sale_no='"+b+"'")
assert call(STAFF+'refund','POST',{'orderNo':no,'afterSaleNo':b,'approvedFen':unit,'decisionVersion':old_version},admin).get('code')!=0 and refund_count(b)==0, 'stale version issued refund'
current=ok(call(STAFF+'detail?afterSaleNo='+b,token=admin),'current decision')['decision']['version']
request={'orderNo':no,'afterSaleNo':b,'approvedFen':unit,'decisionVersion':current}
assert call(STAFF+'refund','POST',{**request,'receiptEventId':'123'},admin).get('code')!=0 and refund_count(b)==0, 'refund-only accepted receipt'
fault.write_text('REFUND_UNAVAILABLE'); assert ok(call(STAFF+'refund','POST',request,admin),'original request')['state']=='REFUND_PENDING' and refund_count(b)==0
fault.write_text('OK'); assert refresh(b)['state']=='REFUND_PENDING' and refund_count(b)==0, 'customer inquiry sent refund'
assert staff_refresh(b)['state']=='REFUND_PENDING' and refund_count(b)==0, 'staff inquiry sent refund'
assert call(STAFF+'refund','POST',{**request,'decisionVersion':''},admin).get('code')!=0 and refund_count(b)==0, 'missing replay version issued'
assert call(STAFF+'refund','POST',{**request,'decisionVersion':str(int(current)+999)},admin).get('code')!=0 and refund_count(b)==0, 'unrelated replay version issued'
fault.write_text('AFTER_REFUND_COMMIT'); assert ok(call(STAFF+'refund','POST',request,admin),'exact replay')['state']=='REFUND_PENDING' and refund_count(b)==1
original_pending=second['refundNo']
query("UPDATE cocoflash_mock_refund SET state='FAILED' WHERE refund_no='"+original_pending+"'")
try:
 inverted=ok(call(path+'detail?afterSaleNo='+b,token=member),'inverted pending result')
 assert inverted['decision']['status']=='VERIFY' and inverted['lines'][0]['occupiedBoxes']==1, 'opposite result freed original quantity'
 inverted_refresh=refresh(b)
 assert inverted_refresh['decision']['status']=='VERIFY' and inverted_refresh['lines'][0]['occupiedBoxes']==1 and refund_count(b)==1, 'refresh accepted opposite result'
 assert call(path+'apply','POST',application('inverted-cap-001',3),member).get('code')!=0, 'opposite result released reserved boxes'
finally:query("UPDATE cocoflash_mock_refund SET state='SUCCESS' WHERE refund_no='"+original_pending+"'")
assert ok(call(path+'detail?afterSaleNo='+b,token=member),'restored pending result')['decision']['status']=='SUCCESS', 'restored original outcome not recognized'

query("UPDATE cocoflash_mock_refund SET refund_no='dddddddddddddddddddddddddddddddd',purpose='fixture-pending-missing' WHERE refund_no='"+original_pending+"'")
try:
 assert query("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE refund_no='"+original_pending+"' OR purpose='AFTER_SALE:"+b+"'")=='0', 'pending missing control still matches'
 fault.write_text('OK')
 assert ok(call(STAFF+'refund','POST',request,admin),'observed replay')['decision']['status']=='VERIFY' and refund_count(b)==0, 'observed pending replay sent again'
finally:query("UPDATE cocoflash_mock_refund SET refund_no='"+original_pending+"',purpose='AFTER_SALE:"+b+"' WHERE refund_no='dddddddddddddddddddddddddddddddd' AND purpose='fixture-pending-missing'")

fault.write_text('OK'); assert refresh(b)['state']=='REFUNDED' and refresh(b)['refund']['amountFen']==unit and refund_count(b)==1
original_refund=ok(call(STAFF+'detail?afterSaleNo='+b,token=admin),'original refund')['refundNo']
query("UPDATE cocoflash_mock_refund SET purpose='fixture-missing',refund_no='dddddddddddddddddddddddddddddddd' WHERE refund_no='"+original_refund+"'")
assert query("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE refund_no='"+original_refund+"' OR purpose='AFTER_SALE:"+b+"'")=='0', 'missing control still matches merchant record'
try:
 disputed=ok(call(STAFF+'detail?afterSaleNo='+b,token=admin),'missing merchant')['decision']
 assert disputed['status']=='VERIFY' and 'REFUND' not in disputed['actions'], 'terminal without merchant proof not withheld'
 assert call(STAFF+'refund','POST',request,admin).get('code')==0 and refund_count(b)==0, 'terminal replay sent a missing refund'
finally:query("UPDATE cocoflash_mock_refund SET refund_no='"+original_refund+"',purpose='AFTER_SALE:"+b+"' WHERE refund_no='dddddddddddddddddddddddddddddddd' AND purpose='fixture-missing'")
assert refund_count(b)==1, 'original merchant record not restored'
call(STAFF+'refund','POST',{'orderNo':no,'afterSaleNo':b,'approvedFen':unit},admin);assert refund_count(b)==1, 'duplicate refund'
return_body=application('return-check-001',1,'RETURN_REFUND');return_body['lines'][0]['parcelId']=parcel
third=apply(return_body);c=third['afterSaleNo'];decision(c,'RETURN_REFUND',unit)
assert refresh(c)['state']=='WAIT_RETURN' and refund_count(c)==0
assert ok(call(path+'tracking','POST',{'afterSaleNo':c,'trackingNo':'TEST1234'},member),'tracking')['trackingNo']=='TEST1234'
query("INSERT INTO cocoflash_mock_return_receipt_item(after_sale_no,line_id,parcel_id,erp_instance,erp_sku_id,boxes,lot,result) VALUES ('"+c+"','"+line+"','"+parcel+"','local-synthetic','TEST-A01',1,'TESTLOT','ACCEPTED')")
assert staff_refresh(c)['state']=='READY_REFUND' and refund_count(c)==0
receipt=ok(call(STAFF+'detail?afterSaleNo='+c,token=admin),'staff detail')['activeReceiptEventId']
original=ok(call(STAFF+'detail?afterSaleNo='+c,token=admin),'staff detail')['refundNo']
body={'orderNo':no,'afterSaleNo':c,'approvedFen':unit,'receiptEventId':receipt}
barrier=Barrier(2)
def simultaneous(_):
 barrier.wait(timeout=10)
 return call(STAFF+'refund','POST',body,admin)
with ThreadPoolExecutor(max_workers=2) as pool:
 replies=list(pool.map(simultaneous,range(2)))
assert all(isinstance(reply.get('code'),int) and reply['code'] < 500 for reply in replies), 'concurrent request returned a system error'
assert any(reply.get('code')==0 for reply in replies), 'both concurrent authorized requests rejected'
def one_request(events):
 assert len(events)==1, 'expected exactly one durable refund request'
 assert events[0]['receiptEventId']==receipt and events[0]['amountFen']==unit, 'request receipt or amount changed'
try:
 one_request([{'receiptEventId':receipt,'amountFen':unit}]*2)
 raise AssertionError('duplicate assertion control failed')
except AssertionError as exc:
 assert str(exc)=='expected exactly one durable refund request'
def check_original():
 detail=ok(call(STAFF+'detail?afterSaleNo='+c,token=admin),'staff detail')
 events=[e for e in detail['events'] if e['action']=='REFUND_REQUEST']
 one_request(events)
 assert detail['refundNo']==original, 'original refund number changed'
 assert query("SELECT COUNT(*) FROM cocoflash_after_sale_event WHERE after_sale_no='"+c+"' AND action='REFUND_REQUEST' AND actor_id IS NOT NULL AND actor_id>0")=='1', 'original actor missing'
 assert query("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE order_no='"+no+"' AND refund_no='"+original+"' AND purpose='AFTER_SALE:"+c+"' AND amount_fen="+str(unit))=='1' and refund_count(c)==1, 'duplicate or mismatched merchant refund'
 return events[0]
saved=check_original()
actor_time=query("SELECT CONCAT(actor_id,'|',created_at) FROM cocoflash_after_sale_event WHERE after_sale_no='"+c+"' AND action='REFUND_REQUEST'")
assert refresh(c)['state']=='REFUNDED' and refund_count(c)==1, 'concurrent issuance did not finish with one refund'
replay=call(STAFF+'refund','POST',body,admin)
assert replay.get('code')==0 and replay['data']['state']=='REFUNDED', 'exact replay did not retain confirmed refund'
changed=call(STAFF+'refund','POST',{**body,'approvedFen':unit+1},admin)
assert changed.get('code')!=0, 'changed amount replay was accepted'
assert check_original()==saved, 'replay changed original request'
assert query("SELECT CONCAT(actor_id,'|',created_at) FROM cocoflash_after_sale_event WHERE after_sale_no='"+c+"' AND action='REFUND_REQUEST'")==actor_time, 'replay changed original actor or time'
assert refresh(c)['state']=='REFUNDED' and refund_count(c)==1, 'replay changed confirmed outcome'
print('Concurrent receipt refund: response codes '+str([r['code'] for r in replies])+', changed amount refused='+str(changed.get('code')!=0)+', request events=1, actors=1, merchant refunds=1')
assert call(path+'apply','POST',application('over-check-0001',2),member).get('code')!=0
assert apply(application('final-check-001',1))['state']=='WAIT_STAFF'
assert call(path+'apply','POST',application('over-check-0002',1),member).get('code')!=0
# Two devices cannot reserve the same last box at once.
q2=ok(call('/app-api/order/cocoflash/quote','POST',{'addressId':address,'lines':[{'skuId':sku,'boxes':1}]},member),'race quote')
o2=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':q2['quoteId'],'submissionKey':'ordinary-race-order','retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},member),'race order')
p2=ok(call('/app-api/order/cocoflash/payment/prepare','POST',{'orderNo':o2['orderNo']},member),'race prepare')
ok(call('/app-api/order/cocoflash/payment/mock-confirm','POST',{'orderNo':o2['orderNo'],'requestId':p2['requestId']},member),'race paid')
query("UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(NOW(3), INTERVAL 120 SECOND) WHERE order_no='"+o2['orderNo']+"'")
def race(key):
    body={'orderNo':o2['orderNo'],'requestKey':key,'requestedRemedy':'REFUND_ONLY','reasonCode':'MISSING','details':'race','lines':[{'lineId':o2['lines'][0]['lineId'],'boxes':1}]}
    return call(path+'apply','POST',body,member)
with ThreadPoolExecutor(max_workers=2) as pool:
    attempts=list(pool.map(race,['ordinary-race-01','ordinary-race-02']))
assert sum(r.get('code')==0 for r in attempts)==1
winner=next(r['data'] for r in attempts if r.get('code')==0);wid=winner['afterSaleNo'];on=o2['orderNo']
# An independently recorded original full refund consumes the same merchant cap.
query("INSERT INTO cocoflash_mock_refund(refund_no,order_no,purpose,transaction_id,amount_fen,state,completed_at) SELECT 'abcdefabcdefabcdefabcdefabcdefab',order_no,'CANCEL_FULL',transaction_id,amount_fen,'SUCCESS',NOW() FROM cocoflash_mock_wechat_trade WHERE order_no='"+on+"'")
before=query("SELECT CONCAT((SELECT state FROM cocoflash_purchase_order WHERE order_no='"+on+"'),':',(SELECT COUNT(*) FROM cocoflash_mock_refund WHERE order_no='"+on+"'))")
review_body={'orderNo':on,'afterSaleNo':wid,'decision':'REFUND_ONLY','reason':'local decision','approvedFen':winner['reservedFen'],'returnAddress':''}
refund_body={'orderNo':on,'afterSaleNo':wid,'approvedFen':winner['reservedFen']}
assert call(STAFF+'review','POST',review_body,admin).get('code')!=0, 'review accepted an already fully refunded original'
assert call(STAFF+'refund','POST',refund_body,admin).get('code')!=0, 'refund accepted an already fully refunded original'
assert query("SELECT COUNT(*) FROM cocoflash_after_sale_event WHERE after_sale_no='"+wid+"' AND action LIKE 'REVIEW_%'")=='0'
assert refund_count(wid)==0 and query("SELECT CONCAT((SELECT state FROM cocoflash_purchase_order WHERE order_no='"+on+"'),':',(SELECT COUNT(*) FROM cocoflash_mock_refund WHERE order_no='"+on+"'))")==before
# Complete seller non-fulfilment includes the original freight once.
q3=ok(call('/app-api/order/cocoflash/quote','POST',{'addressId':address,'lines':[{'skuId':sku,'boxes':1}]},member),'full quote')
o3=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':q3['quoteId'],'submissionKey':'ordinary-full-order','retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},member),'full order')
p3=ok(call('/app-api/order/cocoflash/payment/prepare','POST',{'orderNo':o3['orderNo']},member),'full prepare')
ok(call('/app-api/order/cocoflash/payment/mock-confirm','POST',{'orderNo':o3['orderNo'],'requestId':p3['requestId']},member),'full paid')
query("UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(NOW(3), INTERVAL 120 SECOND) WHERE order_no='"+o3['orderNo']+"'")
full=ok(call(path+'apply','POST',{'orderNo':o3['orderNo'],'requestKey':'ordinary-full-case','requestedRemedy':'REFUND_ONLY','reasonCode':'SELLER_UNABLE','details':'no delivery','lines':[{'lineId':o3['lines'][0]['lineId'],'boxes':1}]},member),'full application')
assert full['reservedFen']==o3['snapshot']['totalFen']
decision(full['afterSaleNo'],'REFUND_ONLY',full['reservedFen'])
# A full merchant refund appearing after review must also block issuance.
query("INSERT INTO cocoflash_mock_refund(refund_no,order_no,purpose,transaction_id,amount_fen,state,completed_at) SELECT 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb',order_no,'CANCEL_FULL',transaction_id,amount_fen,'SUCCESS',NOW() FROM cocoflash_mock_wechat_trade WHERE order_no='"+o3['orderNo']+"'")
assert call(STAFF+'refund','POST',{'orderNo':o3['orderNo'],'afterSaleNo':full['afterSaleNo'],'approvedFen':full['reservedFen']},admin).get('code')!=0 and refund_count(full['afterSaleNo'])==0, 'issuance ignored an intervening full refund'
query("DELETE FROM cocoflash_mock_refund WHERE refund_no='bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb' AND order_no='"+o3['orderNo']+"'")
query("UPDATE cocoflash_purchase_order SET state='HISTORIC_REVIEW' WHERE order_no='"+o3['orderNo']+"'")
assert call(STAFF+'refund','POST',{'orderNo':o3['orderNo'],'afterSaleNo':full['afterSaleNo'],'approvedFen':full['reservedFen']},admin).get('code')!=0 and refund_count(full['afterSaleNo'])==0
query("UPDATE cocoflash_purchase_order SET state='PAID_WAIT_WAREHOUSE' WHERE order_no='"+o3['orderNo']+"'")
assert issue(full['afterSaleNo'],full['reservedFen'])['refund']['amountFen']==o3['snapshot']['totalFen']
# Each returned line uses the signed date of its actual local package.
q4=ok(call('/app-api/order/cocoflash/quote','POST',{'addressId':address,'lines':[{'skuId':sku,'boxes':3}]},member),'dated quote')
o4=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':q4['quoteId'],'submissionKey':'ordinary-date-order','retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},member),'dated order')
p4=ok(call('/app-api/order/cocoflash/payment/prepare','POST',{'orderNo':o4['orderNo']},member),'dated prepare')
paid4=ok(call('/app-api/order/cocoflash/payment/mock-confirm','POST',{'orderNo':o4['orderNo'],'requestId':p4['requestId']},member),'dated paid')
n4=o4['orderNo']; l4=o4['lines'][0]['lineId']; h4=paid4['handoffNo']
query("UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(NOW(3), INTERVAL 10 DAY) WHERE order_no='"+n4+"'")
assert all(c in '0123456789abcdef' for c in l4+h4) and n4.isdigit()
query("INSERT INTO cocoflash_mock_shipment_job(order_no,handoff_no,read_complete) VALUES ('"+n4+"','"+h4+"',1)")
for suffix,days,boxes in [('a',7,2),('b',8,1)]:
    pid='local-'+n4+'-'+suffix
    query("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at,signed_at) VALUES ('"+pid+"','"+n4+"','"+h4+"','TEST','TRACK"+suffix+n4+"',DATE_SUB(NOW(),INTERVAL 10 DAY),DATE_SUB(NOW(),INTERVAL 9 DAY),DATE_SUB(NOW(),INTERVAL "+str(days)+" DAY))")
    query("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) VALUES ('"+pid+"','"+l4+"','local-synthetic','TEST-A01',"+str(boxes)+",'LOT-LOCAL')")
def personal(key,suffix,sealed):
    return {'orderNo':n4,'requestKey':key,'requestedRemedy':'RETURN_REFUND','reasonCode':'PERSONAL','details':'personal','sealed':sealed,'lines':[{'lineId':l4,'boxes':1,'parcelId':'local-'+n4+'-'+suffix}]}
assert ok(call(path+'apply','POST',personal('dated-first-01','a',True),member),'seventh day')['returnPostage']=='BUYER'
assert ok(call(path+'apply','POST',personal('dated-worn-001','a',False),member),'worn manual review')['state']=='WAIT_STAFF'
assert call(path+'apply','POST',personal('dated-expired-1','b',True),member).get('code')!=0
print('Ordinary after-sales HTTP: decline, partial refund, receipt, dates, seller freight, idempotency and concurrent caps passed')
