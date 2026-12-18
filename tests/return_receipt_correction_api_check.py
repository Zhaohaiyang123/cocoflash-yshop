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

import uuid
salt=uuid.uuid4().hex[:12]; api='/app-api/order/cocoflash/after-sales/'
def order_with_parcels(boxes,parcels):
 q=ok(call('/app-api/order/cocoflash/quote','POST',{'addressId':address,'lines':[{'skuId':sku,'boxes':boxes}]},member),'quote')
 o=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':q['quoteId'],'submissionKey':'receipt-order-'+uuid.uuid4().hex,'retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},member),'order')
 p=ok(call('/app-api/order/cocoflash/payment/prepare','POST',{'orderNo':o['orderNo']},member),'prepare')
 paid=ok(call('/app-api/order/cocoflash/payment/mock-confirm','POST',{'orderNo':o['orderNo'],'requestId':p['requestId']},member),'paid')
 no=o['orderNo'];line=o['lines'][0]['lineId'];handoff=paid['handoffNo'];assert no.isdigit() and len(line)==len(handoff)==32
 query("UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(NOW(3),INTERVAL 10 DAY) WHERE order_no='"+no+"'")
 query("INSERT INTO cocoflash_mock_shipment_job(order_no,handoff_no,read_complete) VALUES ('"+no+"','"+handoff+"',1)")
 for index,(days,lots) in enumerate(parcels):
  parcel='receipt-'+no+'-'+str(index)
  query("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at,signed_at) VALUES ('"+parcel+"','"+no+"','"+handoff+"','TEST','TRACK"+no+str(index)+"',DATE_SUB(NOW(),INTERVAL 4 DAY),DATE_SUB(NOW(),INTERVAL 3 DAY),DATE_SUB(NOW(),INTERVAL "+str(days)+" DAY))")
  for lot,qty in lots:query("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) VALUES ('"+parcel+"','"+line+"','local-synthetic','TEST-A01',"+str(qty)+",'"+lot+"')")
 return o

def apply(o,parcel,boxes,key=None):
 line={'lineId':o['lines'][0]['lineId'],'boxes':boxes}
 if parcel is not None:line['parcelId']=parcel
 return call(api+'apply','POST',{'orderNo':o['orderNo'],'requestKey':key or 'receipt-case-'+uuid.uuid4().hex,'requestedRemedy':'RETURN_REFUND','reasonCode':'QUALITY','details':'synthetic','lines':[line]},member)
def decision(case,amount):return review(case,'RETURN_REFUND',amount)
def receipt(case,line,parcel,boxes,lot):query("INSERT INTO cocoflash_mock_return_receipt_item(after_sale_no,line_id,parcel_id,erp_instance,erp_sku_id,boxes,lot,result) VALUES ('"+case+"','"+line+"','"+(parcel or '')+"','local-synthetic','TEST-A01',"+str(boxes)+",'"+lot+"','ACCEPTED')")
def refresh(case):return ok(call(api+'refresh','POST',{'afterSaleNo':case},member),'refresh')
def wait_auto(case,state):
 deadline=time.monotonic()+25
 while time.monotonic()<deadline:
  result=refresh(case)
  if result['state']==state:return result
  time.sleep(.2)
 raise AssertionError('automatic recovery did not reach '+state+'; last='+str(result.get('state')))

def cnt(case):return int(query("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE purpose='AFTER_SALE:"+case+"'"))
def detail(case):return ok(call(STAFF+'detail?afterSaleNo='+case,token=admin),'staff detail')
def retired(view,expected,stage):
 actual=view.get('unissuedRetiredReceiptEventIds')
 assert isinstance(actual,list) and actual==sorted(expected,key=int) and all(isinstance(v,str) and v.isdecimal() and int(v)>0 for v in actual), stage+' retired proof incorrect'
def no_customer_proof(case,stage):
 customer=ok(call(api+'detail?afterSaleNo='+case,token=member),'customer detail')
 assert 'unissuedRetiredReceiptEventIds' not in customer and 'issuedReceiptEventId' not in customer and 'waitingHistoryConflict' not in customer, stage+' disclosed staff-only proof'
def resolution(case,eh,line,parcel,boxes,amount,expect_ok=True):
 assert len(eh)==64 and all(c in '0123456789abcdef' for c in eh)
 lots=query("SELECT DISTINCT lot FROM cocoflash_mock_return_receipt_item WHERE after_sale_no='"+case+"' AND line_id='"+line+"' AND parcel_id='"+(parcel or '')+"'").splitlines();assert len(lots)==1 and lots[0].isalnum()
 body={'orderNo':case_order(case),'afterSaleNo':case,'evidenceHash':eh,'reason':'reviewed receipt','approvedFen':amount,'lines':[{'lineId':line,'parcelId':parcel or '', 'lot':lots[0],'boxes':boxes}]}
 result=call(STAFF+'resolve','POST',body,admin)
 if expect_ok:return ok(result,'resolve receipt')
 assert result.get('code')!=0, 'untrusted receipt resolution accepted'
def settle(case,amount):
 observed=staff_refresh(case)
 assert observed['state']=='READY_REFUND' and not observed['canResolveReceipt'] and cnt(case)==0
 return issue(case,amount,detail(case)['activeReceiptEventId'])

o=order_with_parcels(4,[(1,[('LOTA',2)]),(2,[('LOTB',2)])]);no=o['orderNo'];line=o['lines'][0]['lineId'];unit=o['lines'][0]['unitFen'];pa='receipt-'+no+'-0';pb='receipt-'+no+'-1'
# A foreign order claiming this case purpose must never create or replace a refund.
probe=order_with_parcels(1,[(0,[('REFCHK',1)])]);pn=probe['orderNo'];pl=probe['lines'][0]['lineId'];pu=probe['lines'][0]['unitFen'];pp='receipt-'+pn+'-0'
pc=ok(apply(probe,pp,1),'reference conflict case')['afterSaleNo']
def foreign_fact(case,amount):
 ref=uuid.uuid4().hex
 query("INSERT INTO cocoflash_mock_refund(order_no,refund_no,purpose,transaction_id,amount_fen,state,completed_at) SELECT order_no,'"+ref+"','AFTER_SALE:"+case+"',transaction_id,"+str(amount)+",'SUCCESS',NOW(3) FROM cocoflash_mock_wechat_trade WHERE order_no='"+no+"'")
 assert query("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE refund_no='"+ref+"' AND order_no='"+no+"' AND purpose='AFTER_SALE:"+case+"'")=='1'
 return ref
def clear_foreign(ref):query("DELETE FROM cocoflash_mock_refund WHERE refund_no='"+ref+"'")
clean_waiting=detail(pc);original_ref=clean_waiting['refundNo'];original_events=clean_waiting['events']
assert clean_waiting['state']=='WAIT_STAFF' and clean_waiting.get('waitingHistoryConflict') is False and clean_waiting['reviewBlockedReason'] is None
no_customer_proof(pc,'clean foreign-history control')
# A conflicting row alone does not prove this application issued an instruction.
for label,source_order,refund_ref,purpose in (
 ('foreign-purpose',no,uuid.uuid4().hex,'AFTER_SALE:'+pc),
 ('foreign-reference',no,original_ref,'AFTER_SALE:'+uuid.uuid4().hex),
 ('same-order-purpose',pn,uuid.uuid4().hex,'AFTER_SALE:'+pc),
 ('same-order-reference',pn,original_ref,'AFTER_SALE:'+uuid.uuid4().hex)):
 query("INSERT INTO cocoflash_mock_refund(order_no,refund_no,purpose,transaction_id,amount_fen,state,completed_at) SELECT order_no,'"+refund_ref+"','"+purpose+"',transaction_id,"+str(pu)+",'SUCCESS',NOW(3) FROM cocoflash_mock_wechat_trade WHERE order_no='"+source_order+"'")
 try:
  waiting=detail(pc)
  assert waiting['state']=='WAIT_STAFF' and waiting.get('waitingHistoryConflict') is True and waiting['canDeclineOnly'] is False and waiting['refundNo']==original_ref and waiting['refund'] is None and '待核实' in waiting['reviewBlockedReason'], label+' misrepresented foreign payment as an instruction'
  assert query("SELECT CONCAT(state,'|',refund_no) FROM cocoflash_after_sale WHERE after_sale_no='"+pc+"'")=='WAIT_STAFF|'+original_ref and waiting['events']==original_events, label+' changed stored waiting history'
  assert query("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE order_no='"+pn+"' AND refund_no='"+original_ref+"' AND purpose='AFTER_SALE:"+pc+"'")=='0', label+' fixture accidentally created an original payment'
  for state,expected in (('WAIT_STAFF',1),('REFUND_PENDING',0)):
   queue=ok(call(STAFF+'page?page=1&pageSize=20&state='+state+'&keyword='+pc,token=admin),'foreign waiting queue')
   assert queue['total']==expected and (not expected or (queue['list'][0]['state']=='WAIT_STAFF' and queue['list'][0].get('waitingHistoryConflict') is True)), label+' incorrect queue/filter'
  buyer=ok(call(api+'detail?afterSaleNo='+pc,token=member),'foreign waiting buyer')
  assert buyer['state']=='WAIT_STAFF' and buyer['refundNo']==original_ref and buyer['lines'][0]['occupiedBoxes']==1 and 'waitingHistoryConflict' not in buyer, label+' changed buyer original or exposed staff proof'
  for action in ('RETURN_REFUND','DECLINED'):
   body={'orderNo':pn,'afterSaleNo':pc,'decision':action,'reason':'local decision','approvedFen':pu if action=='RETURN_REFUND' else 0,'returnAddress':'local return instructions' if action=='RETURN_REFUND' else ''}
   assert call(STAFF+'review','POST',body,admin).get('code')!=0, label+' permitted '+action
  assert detail(pc)['events']==original_events and query("SELECT state FROM cocoflash_after_sale WHERE after_sale_no='"+pc+"'")=='WAIT_STAFF', label+' wrote a decision'
 finally:clear_foreign(refund_ref)
 recovered=detail(pc);assert recovered['state']=='WAIT_STAFF' and recovered.get('waitingHistoryConflict') is False and recovered['reviewBlockedReason'] is None and recovered['refundNo']==original_ref and recovered['events']==original_events, label+' did not restore the original waiting case'
 queue=ok(call(STAFF+'page?page=1&pageSize=20&state=WAIT_STAFF&keyword='+pc,token=admin),'restored waiting queue')
 assert queue['total']==1 and queue['list'][0]['state']=='WAIT_STAFF' and queue['list'][0].get('waitingHistoryConflict') is False, label+' left a stale queue warning'
foreign=foreign_fact(pc,pu)
try:
 waiting=detail(pc);assert waiting['state']=='WAIT_STAFF' and waiting.get('waitingHistoryConflict') is True and '待核实' in waiting['reviewBlockedReason'] and '待核实' in waiting['refundReason']
 assert call(STAFF+'review','POST',{'orderNo':pn,'afterSaleNo':pc,'decision':'RETURN_REFUND','reason':'local decision','approvedFen':pu,'returnAddress':'local return instructions'},admin).get('code')!=0, 'foreign purpose permitted review'
finally:clear_foreign(foreign)
decision(pc,pu);receipt(pc,pl,pp,1,'REFCHK');staff_refresh(pc)
ready=detail(pc);pe=ready['activeReceiptEventId'];assert pe and cnt(pc)==0
foreign=foreign_fact(pc,pu)
try:
 blocked=detail(pc);assert '待核实' in blocked['reviewBlockedReason'] and '待核实' in blocked['refundReason'] and blocked['activeReceiptEventId'] is None
 assert call(STAFF+'refund','POST',{'orderNo':pn,'afterSaleNo':pc,'approvedFen':pu,'receiptEventId':pe},admin).get('code')!=0, 'foreign purpose permitted initial refund'
 assert query("SELECT COUNT(*) FROM cocoflash_after_sale_event WHERE after_sale_no='"+pc+"' AND action='REFUND_REQUEST'")=='0' and cnt(pc)==1
finally:clear_foreign(foreign)
fault.write_text('REFUND_UNAVAILABLE')
try:assert issue(pc,pu,pe)['state']=='REFUND_PENDING' and cnt(pc)==0
finally:fault.write_text('OK')
foreign=foreign_fact(pc,pu)
try:
 blocked=refresh(pc);assert blocked['state']=='REFUND_PENDING' and blocked['refund'] is None and '待核实' in blocked['refundReason'] and cnt(pc)==1
 assert query("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE order_no='"+pn+"' AND purpose='AFTER_SALE:"+pc+"'")=='0', 'pending refresh created refund'
finally:clear_foreign(foreign)
assert refresh(pc)['state']=='REFUND_PENDING' and staff_refresh(pc)['state']=='REFUND_PENDING' and cnt(pc)==0, 'lookup sent the pending refund'
assert issue(pc,pu,pe)['state']=='REFUNDED' and cnt(pc)==1, 'matching authorized request failed recovery'
foreign=foreign_fact(pc,pu)
try:
 blocked=detail(pc);assert blocked['state']=='REFUND_PENDING' and blocked['refund'] is None and '待核实' in blocked['refundReason'] and cnt(pc)==2
 assert apply(probe,pp,1).get('code')!=0, 'conflicting terminal facts released quantities'
 assert refresh(pc)['state']=='REFUND_PENDING' and cnt(pc)==2, 'conflicting terminal facts created payment'
finally:clear_foreign(foreign)
assert refresh(pc)['state']=='REFUNDED' and cnt(pc)==1, 'original terminal fact not restored'
query("INSERT INTO cocoflash_after_sale_event(after_sale_no,action,actor_id,reason,amount_fen,created_at,receipt_event_id) SELECT after_sale_no,action,actor_id,reason,amount_fen+1,created_at,receipt_event_id FROM cocoflash_after_sale_event WHERE after_sale_no='"+pc+"' AND action='REFUND_REQUEST'")
try:
 assert query("SELECT COUNT(*) FROM cocoflash_after_sale_event WHERE after_sale_no='"+pc+"' AND action='REFUND_REQUEST'")=='2'
 assert detail(pc)['state']=='REFUND_PENDING' and detail(pc)['refund'] is None and detail(pc)['issuedReceiptEventId'] is None, 'contradictory request treated as settled'
finally:query("DELETE FROM cocoflash_after_sale_event WHERE after_sale_no='"+pc+"' AND action='REFUND_REQUEST' AND amount_fen="+str(pu+1))
query("UPDATE cocoflash_after_sale_event SET receipt_event_id=0 WHERE after_sale_no='"+pc+"' AND action='REFUND_REQUEST'")
try:assert detail(pc)['state']=='REFUND_PENDING' and detail(pc)['refund'] is None, 'foreign receipt event treated as settled'
finally:query("UPDATE cocoflash_after_sale_event SET receipt_event_id="+pe+" WHERE after_sale_no='"+pc+"' AND action='REFUND_REQUEST'")
assert refresh(pc)['state']=='REFUNDED' and cnt(pc)==1, 'restored request failed exact readback'
query("UPDATE cocoflash_after_sale_event SET reason='altered review' WHERE after_sale_no='"+pc+"' AND action='REVIEW_RETURN_REFUND'")
try:
 assert call(STAFF+'refund','POST',{'orderNo':pn,'afterSaleNo':pc,'approvedFen':pu,'receiptEventId':pe},admin).get('code')!=0 and cnt(pc)==1, 'replay accepted inconsistent original authorization'
finally:query("UPDATE cocoflash_after_sale_event SET reason='local decision' WHERE after_sale_no='"+pc+"' AND action='REVIEW_RETURN_REFUND'")
assert detail(pc)['refund']['state']=='SUCCESS' and cnt(pc)==1, 'restored original lost booked outcome'


# A prior approval plus a conflicting foreign row is still not an issued instruction.
prior_order=order_with_parcels(1,[]);prior_no=prior_order['orderNo'];prior_line=prior_order['lines'][0]['lineId'];prior_unit=prior_order['lines'][0]['unitFen']
prior_case=ok(call(api+'apply','POST',{'orderNo':prior_no,'requestKey':'foreign-review-'+uuid.uuid4().hex,'requestedRemedy':'REFUND_ONLY','reasonCode':'QUALITY','details':'synthetic','lines':[{'lineId':prior_line,'boxes':1}]},member),'prior reviewed waiting case')['afterSaleNo']
review(prior_case,'REFUND_ONLY',prior_unit)
query("UPDATE cocoflash_after_sale SET state='WAIT_STAFF' WHERE after_sale_no='"+prior_case+"'")
prior_ref=foreign_fact(prior_case,prior_unit)
try:
 held=detail(prior_case);assert held['state']=='WAIT_STAFF' and held.get('waitingHistoryConflict') is True and held['canDeclineOnly'] is False and '待核实' in held['reviewBlockedReason'] and held['refund'] is None, 'foreign row turned review-only history into an instruction'
 assert query("SELECT state FROM cocoflash_after_sale WHERE after_sale_no='"+prior_case+"'")=='WAIT_STAFF' and cnt(prior_case)==1
 assert call(STAFF+'review','POST',{'orderNo':prior_no,'afterSaleNo':prior_case,'decision':'DECLINED','reason':'synthetic','approvedFen':0,'returnAddress':''},admin).get('code')!=0, 'foreign reviewed case allowed decline'
finally:clear_foreign(prior_ref)
assert detail(prior_case)['state']=='WAIT_STAFF' and detail(prior_case).get('waitingHistoryConflict') is True and cnt(prior_case)==0, 'removing foreign row erased the original prior review'

a=ok(apply(o,pa,1),'matching case')['afterSaleNo'];decision(a,unit);receipt(a,line,pa,1,'LOTA')
assert not detail(a)['canResolveReceipt'], 'matching receipt offered discrepancy resolution'
assert settle(a,unit)['state']=='REFUNDED' and cnt(a)==1 and refresh(a)['state']=='REFUNDED'
b=ok(apply(o,pa,1),'mismatch case')['afterSaleNo'];decision(b,unit);receipt(b,line,pa,1,'WRONGLOT');r=refresh(b);assert r['state']=='WAIT_RETURN' and '不符' in detail(b)['receiptReason'] and cnt(b)==0
# Parcel A is fully allocated even though parcel B still has two boxes.
assert apply(o,pa,1).get('code')!=0
observed=detail(b);old=observed['receiptHash']
assert observed['canResolveReceipt']
assert [{k:item[k] for k in ('lineId','parcelId','lot','boxes','result')} for item in observed['warehouseReceiptItems']]==[{'lineId':line,'parcelId':pa,'lot':'WRONGLOT','boxes':1,'result':'ACCEPTED'}]
base_resolution={'orderNo':no,'afterSaleNo':b,'evidenceHash':old,'reason':'reviewed receipt','approvedFen':unit,'lines':[{'lineId':line,'parcelId':pa,'lot':'WRONGLOT','boxes':1}]}
for invalid in ({**base_resolution,'approvedFen':unit+1}, {**base_resolution,'lines':[{'lineId':line,'parcelId':pa,'lot':'WRONGLOT','boxes':2}]}, {**base_resolution,'lines':[{'lineId':line,'parcelId':pa,'lot':'OTHER','boxes':1}]}):
 assert call(STAFF+'resolve','POST',invalid,admin).get('code')!=0, 'mismatched receipt resolution accepted'
assert cnt(b)==0
resolution(b,old,line,pa,1,unit)
old_b_id=detail(b)['activeReceiptEventId']
# Any changed receipt makes that explicit resolution stale.
query("UPDATE cocoflash_mock_return_receipt_item SET lot='WRONGLOT2' WHERE after_sale_no='"+b+"'")
assert call(STAFF+'refund','POST',{'orderNo':no,'afterSaleNo':b,'approvedFen':unit,'receiptEventId':old_b_id},admin).get('code')!=0 and cnt(b)==0, 'stale receipt refunded before refresh'
r=refresh(b);assert r['state']=='WAIT_RETURN' and cnt(b)==0
new=detail(b)['receiptHash'];assert new!=old
resolution(b,old,line,pa,1,unit,expect_ok=False)
assert cnt(b)==0, 'stale receipt authorized refund'
resolution(b,new,line,pa,1,unit)
assert settle(b,unit)['state']=='REFUNDED' and cnt(b)==1
# Each correction keeps the earlier event, but only the current event authorizes issuance.
# The order and all receipt rows below are disposable synthetic fixtures.
foreign_id=detail(a)['activeReceiptEventId']
for variant in ('short','full','same','lower','successive'):
 h=order_with_parcels(2,[(0,[('HISTORYLOT',2)])]);hn=h['orderNo'];hl=h['lines'][0]['lineId'];hp='receipt-'+hn+'-0';hu=h['lines'][0]['unitFen']
 hc=ok(apply(h,hp,2),'history '+variant)['afterSaleNo'];decision(hc,2*hu);receipt(hc,hl,hp,1,'HISTORYLOT');refresh(hc)
 first_amount=hu-100 if variant=='short' else hu
 resolution(hc,detail(hc)['receiptHash'],hl,hp,1,first_amount)
 first=detail(hc);first_id=first['activeReceiptEventId']
 retired(first,[],variant+' initial');no_customer_proof(hc,variant+' initial')
 assert isinstance(first_id,str) and first_id.isdecimal() and int(first_id)>0, variant+' invalid initial event ID'
 assert all(isinstance(e['eventId'],str) and e['eventId'].isdecimal() and int(e['eventId'])>0 for e in first['events']), variant+' event IDs not decimal strings'
 old_event=next(e for e in first['events'] if e['eventId']==first_id)
 assert old_event['action']=='RECEIPT_RESOLUTION' and old_event['receiptHash']==first['receiptHash'] and old_event['receiptBoxes']==1, variant+' initial event evidence differs'
 assert cnt(hc)==0, variant+' decision issued without separate confirmation'
 query("UPDATE cocoflash_mock_return_receipt_item SET "+("boxes=2" if variant=='full' else "result='DAMAGED'")+" WHERE after_sale_no='"+hc+"'")
 changed=detail(hc)
 assert changed['receiptVerified'] is False and changed['receiptStatus']=='PENDING', variant+' changed evidence still verified'
 retired(changed,[],variant+' before reset')
 stale_body={'orderNo':hn,'afterSaleNo':hc,'approvedFen':first_amount,'receiptEventId':first_id}
 assert call(STAFF+'refund','POST',stale_body,admin).get('code')!=0 and cnt(hc)==0, variant+' invalidated event issued'
 reset=refresh(hc);assert reset['state']=='WAIT_RETURN', variant+' changed receipt not reset'
 assert 'unissuedRetiredReceiptEventIds' not in reset, variant+' customer refresh disclosed staff-only proof'
 retired(detail(hc),[first_id],variant+' after reset');no_customer_proof(hc,variant+' after reset')
 if variant=='successive':
  query("UPDATE cocoflash_after_sale_event SET receipt_hash=NULL WHERE id="+first_id)
  try:retired(detail(hc),[],'incomplete historical receipt')
  finally:query("UPDATE cocoflash_after_sale_event SET receipt_hash='"+old_event['receiptHash']+"' WHERE id="+first_id)
  retired(detail(hc),[first_id],'restored historical receipt')
  snapshot_where=" WHERE after_sale_no='"+hc+"' AND evidence_hash='"+old_event['receiptHash']+"'"
  assert query("SELECT COUNT(*) FROM cocoflash_return_receipt_evidence"+snapshot_where)=='1', 'historical snapshot fixture missing'
  snapshot_hex=query("SELECT HEX(evidence_json) FROM cocoflash_return_receipt_evidence"+snapshot_where)
  assert snapshot_hex and all(c in '0123456789ABCDEF' for c in snapshot_hex), 'historical snapshot fixture invalid'
  query("UPDATE cocoflash_return_receipt_evidence SET evidence_json='null'"+snapshot_where)
  try:
   assert query("SELECT JSON_TYPE(evidence_json) FROM cocoflash_return_receipt_evidence"+snapshot_where)=='NULL', 'historical JSON null fixture invalid'
   retired(detail(hc),[],'historical JSON null snapshot')
  finally:
   query("UPDATE cocoflash_return_receipt_evidence SET evidence_json=CONVERT(UNHEX('"+snapshot_hex+"') USING utf8mb4)"+snapshot_where)
  assert query("SELECT HEX(evidence_json) FROM cocoflash_return_receipt_evidence"+snapshot_where)==snapshot_hex, 'historical snapshot not restored exactly'
  retired(detail(hc),[first_id],'restored historical JSON snapshot')
  foreign_refund=uuid.uuid4().hex
  query("INSERT INTO cocoflash_mock_refund(order_no,refund_no,purpose,transaction_id,amount_fen,state,completed_at) SELECT order_no,'"+foreign_refund+"','AFTER_SALE:"+hc+"',transaction_id,"+str(hu)+",'SUCCESS',NOW(3) FROM cocoflash_mock_wechat_trade WHERE order_no='"+no+"'")
  try:
   assert query("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE refund_no='"+foreign_refund+"' AND order_no='"+no+"' AND purpose='AFTER_SALE:"+hc+"'")=='1', 'foreign refund control fixture missing'
   retired(detail(hc),[],'foreign order conflicting refund purpose')
  finally:query("DELETE FROM cocoflash_mock_refund WHERE refund_no='"+foreign_refund+"'")
  retired(detail(hc),[first_id],'foreign refund control removed')
 if variant=='full':
  assert staff_refresh(hc)['state']=='READY_REFUND';amount=2*hu
 else:
  amount=hu-100 if variant=='lower' else hu
  resolution(hc,detail(hc)['receiptHash'],hl,hp,1,amount)
 current=detail(hc);current_id=current['activeReceiptEventId']
 retired(current,[first_id],variant+' superseded');no_customer_proof(hc,variant+' superseded')
 assert current_id!=first_id and isinstance(current_id,str) and current_id.isdecimal() and int(current_id)>0, variant+' current event not replaced'
 assert next(e for e in current['events'] if e['eventId']==first_id)==old_event, variant+' old receipt event changed or missing'
 active=next(e for e in current['events'] if e['eventId']==current_id)
 assert active['action']==('RECEIPT_MATCHED' if variant=='full' else 'RECEIPT_RESOLUTION') and active['receiptHash']==current['receiptHash'] and active['receiptBoxes']==(2 if variant=='full' else 1), variant+' current event evidence differs'
 assert current['approvedFen']==amount and cnt(hc)==0 and current['receiptStatus']=='VERIFIED' and current['issuedReceiptEventId'] is None, variant+' correction issued without separate confirmation'
 if variant=='same':
  query("UPDATE cocoflash_after_sale_event SET receipt_boxes=2 WHERE id="+current_id)
  try:
   invalid=detail(hc);assert invalid['receiptStatus']=='PENDING' and invalid['receiptVerified'] is False and invalid['activeReceiptEventId'] is None and invalid['issuedReceiptEventId'] is None, 'altered ready receipt reported verified'
  finally:query("UPDATE cocoflash_after_sale_event SET receipt_boxes=1 WHERE id="+current_id)
 if variant=='successive':
  query("UPDATE cocoflash_mock_return_receipt_item SET result='ACCEPTED' WHERE after_sale_no='"+hc+"'")
  assert call(STAFF+'refund','POST',{'orderNo':hn,'afterSaleNo':hc,'approvedFen':amount,'receiptEventId':current_id},admin).get('code')!=0 and cnt(hc)==0, 'successive invalidated event issued'
  retired(detail(hc),[],'successive before second reset')
  refresh(hc);retired(detail(hc),[first_id,current_id],'successive after second reset')
  resolution(hc,detail(hc)['receiptHash'],hl,hp,1,hu)
  later=detail(hc);assert later['activeReceiptEventId'] not in (first_id,current_id) and next(e for e in later['events'] if e['eventId']==current_id)==active and next(e for e in later['events'] if e['eventId']==first_id)==old_event, 'successive history lost'
  retired(later,[first_id,current_id],'successive superseded')
  current=later;current_id=later['activeReceiptEventId'];amount=hu
 base_issue={'orderNo':hn,'afterSaleNo':hc,'approvedFen':amount}
 for label,body in [('missing',base_issue),('invalid',{**base_issue,'receiptEventId':'0'}),('foreign',{**base_issue,'receiptEventId':foreign_id}),('prior',{**base_issue,'receiptEventId':first_id}),('wrong amount',{**base_issue,'receiptEventId':current_id,'approvedFen':amount+1})]:
  assert call(STAFF+'refund','POST',body,admin).get('code')!=0 and cnt(hc)==0, variant+' '+label+' decision issued'
 if first_amount!=amount:
  assert call(STAFF+'refund','POST',{**base_issue,'receiptEventId':current_id,'approvedFen':first_amount},admin).get('code')!=0 and cnt(hc)==0, variant+' stale amount issued'
 request={**base_issue,'receiptEventId':current_id}
 paid=ok(call(STAFF+'refund','POST',request,admin),variant+' issue')
 assert paid['state']=='REFUNDED' and paid['refund']['amountFen']==amount and paid['issuedReceiptEventId']==current_id and cnt(hc)==1, variant+' exact issue failed'
 retired(detail(hc),[],variant+' after refund');no_customer_proof(hc,variant+' after refund')
 assert ok(call(STAFF+'refund','POST',request,admin),variant+' duplicate')['state']=='REFUNDED' and cnt(hc)==1, variant+' duplicate issued twice'
 if variant=='same':
  query("UPDATE cocoflash_after_sale_event SET receipt_boxes=2 WHERE id="+current_id)
  try:
   invalid=detail(hc);assert invalid['receiptStatus']=='PENDING' and invalid['receiptVerified'] is False and invalid['activeReceiptEventId'] is None and invalid['issuedReceiptEventId']==current_id and invalid['state']=='REFUNDED' and invalid['refund']['amountFen']==amount and cnt(hc)==1, 'altered settled receipt changed payment truth'
  finally:query("UPDATE cocoflash_after_sale_event SET receipt_boxes=1 WHERE id="+current_id)
  assert first_amount==amount and first_id!=current_id and old_event['receiptHash']!=active['receiptHash']
  query("UPDATE cocoflash_after_sale_event SET receipt_event_id="+first_id+" WHERE after_sale_no='"+hc+"' AND action='REFUND_REQUEST'")
  try:
   disputed=detail(hc);assert disputed['state']=='REFUND_PENDING' and disputed['refund'] is None and disputed['issuedReceiptEventId'] is None and cnt(hc)==1, 'same-amount retired receipt accepted as payment authority'
  finally:query("UPDATE cocoflash_after_sale_event SET receipt_event_id="+current_id+" WHERE after_sale_no='"+hc+"' AND action='REFUND_REQUEST'")
  assert detail(hc)['state']=='REFUNDED' and cnt(hc)==1, 'restored receipt event failed merchant readback'
  query("UPDATE cocoflash_mock_return_receipt_item SET result='ACCEPTED' WHERE after_sale_no='"+hc+"'")
  corrected=detail(hc);assert corrected['activeReceiptEventId'] is None and corrected['receiptStatus']=='PENDING' and corrected['issuedReceiptEventId']==current_id and corrected['state']=='REFUNDED' and corrected['refund']['amountFen']==amount and cnt(hc)==1, 'physical correction invalidated confirmed merchant result'

# A correction during an uncertain submission cannot create a first or second payment.
# The original request event and refund reference remain the recovery authority.
for mode in ('REFUND_UNAVAILABLE','AFTER_REFUND_COMMIT'):
 k=order_with_parcels(2,[(0,[('RECOVERYLOT',2)])]);kn=k['orderNo'];kl=k['lines'][0]['lineId'];kp='receipt-'+kn+'-0';ku=k['lines'][0]['unitFen']
 kc=ok(apply(k,kp,2),'pending correction '+mode)['afterSaleNo'];decision(kc,2*ku);receipt(kc,kl,kp,1,'RECOVERYLOT');refresh(kc)
 resolution(kc,detail(kc)['receiptHash'],kl,kp,1,ku)
 prior_id=detail(kc)['activeReceiptEventId']
 query("UPDATE cocoflash_mock_return_receipt_item SET result='DAMAGED' WHERE after_sale_no='"+kc+"'")
 refresh(kc);resolution(kc,detail(kc)['receiptHash'],kl,kp,1,ku)
 retired(detail(kc),[prior_id],mode+' before intent')
 before=detail(kc);event_id=before['activeReceiptEventId'];refund_no=before['refundNo']
 assert isinstance(event_id,str) and event_id.isdecimal() and int(event_id)>0 and cnt(kc)==0, mode+' initial authority invalid'
 request={'orderNo':kn,'afterSaleNo':kc,'approvedFen':ku,'receiptEventId':event_id}
 fault.write_text(mode)
 try:
  pending=ok(call(STAFF+'refund','POST',request,admin),mode+' initial submission')
  expected_count=0 if mode=='REFUND_UNAVAILABLE' else 1
  assert pending['state']=='REFUND_PENDING' and cnt(kc)==expected_count, mode+' initial merchant outcome incorrect'
  saved=detail(kc);retired(saved,[],mode+' after intent');no_customer_proof(kc,mode+' after intent')
  assert saved['issuedReceiptEventId']==event_id and saved['receiptStatus']=='VERIFIED', mode+' missing issued evidence'
  query("UPDATE cocoflash_after_sale_event SET receipt_boxes=2 WHERE id="+event_id)
  try:
   invalid=detail(kc);assert invalid['receiptStatus']=='PENDING' and invalid['receiptVerified'] is False and invalid['activeReceiptEventId'] is None and invalid['issuedReceiptEventId']==event_id and cnt(kc)==expected_count, mode+' inconsistent current receipt status'
  finally:query("UPDATE cocoflash_after_sale_event SET receipt_boxes=1 WHERE id="+event_id)
  requests=[e for e in saved['events'] if e['action']=='REFUND_REQUEST']
  assert saved['orderNo']==kn and saved['afterSaleNo']==kc and saved['refundNo']==refund_no and len(requests)==1 and requests[0]['receiptEventId']==event_id and requests[0]['amountFen']==ku, mode+' original request binding lost'
  query("UPDATE cocoflash_mock_return_receipt_item SET boxes=2 WHERE after_sale_no='"+kc+"'")
  changed=detail(kc)
  assert changed['receiptVerified'] is False and changed['receiptStatus']=='PENDING' and changed['activeReceiptEventId'] is None and changed['issuedReceiptEventId']==event_id, mode+' corrected receipt remains authoritative'
  retired(changed,[],mode+' changed after intent')
 finally:
  fault.write_text('OK')
 recovered=refresh(kc)
 assert recovered['orderNo']==kn and recovered['afterSaleNo']==kc and recovered['refundNo']==refund_no, mode+' recovery changed original reference'
 assert cnt(kc)==expected_count, mode+' correction created a merchant refund'
 if mode=='REFUND_UNAVAILABLE':
  assert recovered['state']=='REFUND_PENDING' and recovered['refund'] is None, mode+' missing merchant fact became a result'
 else:
  assert recovered['state']=='REFUNDED' and recovered['refund']['state']=='SUCCESS' and recovered['refund']['amountFen']==ku, mode+' existing success not recovered'
  assert query("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE refund_no='"+refund_no+"' AND order_no='"+kn+"' AND purpose='AFTER_SALE:"+kc+"' AND amount_fen="+str(ku)+" AND state='SUCCESS'")=='1', mode+' merchant success does not match original request'
 # A retry cannot use the correction to cause any additional merchant payment.
 call(STAFF+'refund','POST',request,admin)
 for invalid in ({'orderNo':kn,'afterSaleNo':kc,'approvedFen':2*ku,'receiptEventId':event_id}, {'orderNo':kn,'afterSaleNo':kc,'approvedFen':ku}):
  assert call(STAFF+'refund','POST',invalid,admin).get('code')!=0 and cnt(kc)==expected_count, mode+' changed or missing authority created a payment'
 after=detail(kc);retired(after,[],mode+' after recovery');no_customer_proof(kc,mode+' after recovery')
 requests_after=[e for e in after['events'] if e['action']=='REFUND_REQUEST']
 assert cnt(kc)==expected_count and after['refundNo']==refund_no and len(requests_after)==1 and requests_after[0]==requests[0], mode+' retry changed the bound request or payment count'

c=ok(apply(o,pb,2),'short case')['afterSaleNo'];decision(c,2*unit);receipt(c,line,pb,1,'LOTB');r=refresh(c);assert r['state']=='WAIT_RETURN' and '数量不符' in detail(c)['receiptReason'] and cnt(c)==0
resolution(c,detail(c)['receiptHash'],line,pb,1,unit)
r=settle(c,unit);assert r['state']=='REFUNDED' and r['refund']['amountFen']==unit and cnt(c)==1
assert refresh(c)['lines'][0]['effectiveBoxes']==1
# The approved one-box remainder is released only after the merchant confirms the reduced refund.
d=ok(apply(o,pb,1),'remaining case')['afterSaleNo'];decision(d,unit);receipt(d,line,pb,1,'LOTB');assert settle(d,unit)['state']=='REFUNDED' and cnt(d)==1
# Multiple actual lots in the same parcel are individually verified.
x=order_with_parcels(2,[(0,[('MULTIA',1),('MULTIB',1)])]);xn=x['orderNo'];xl=x['lines'][0]['lineId'];xp='receipt-'+xn+'-0';xc=ok(apply(x,xp,2),'multiple lots')['afterSaleNo'];decision(xc,2*x['lines'][0]['unitFen']);receipt(xc,xl,xp,1,'MULTIA');receipt(xc,xl,xp,1,'MULTIB');assert settle(xc,2*x['lines'][0]['unitFen'])['state']=='REFUNDED' and cnt(xc)==1
# Shipment-less return never becomes a match; explicit typed ERP case resolution is required.
y=order_with_parcels(1,[]);yn=y['orderNo'];yl=y['lines'][0]['lineId'];yc=ok(apply(y,None,1),'unlinked case')['afterSaleNo'];decision(yc,y['lines'][0]['unitFen']);receipt(yc,yl,None,1,'UNLINKED');rr=refresh(yc);assert rr['state']=='WAIT_RETURN' and cnt(yc)==0
resolution(yc,detail(yc)['receiptHash'],yl,None,1,y['lines'][0]['unitFen']);assert settle(yc,y['lines'][0]['unitFen'])['state']=='REFUNDED' and cnt(yc)==1
# Conflicting legacy and typed receipts remain visible and require review, even if both look plausible.
z=order_with_parcels(1,[(0,[('MIXLOT',1)])]);zn=z['orderNo'];zl=z['lines'][0]['lineId'];zp='receipt-'+zn+'-0';zc=ok(apply(z,zp,1),'mixed source')['afterSaleNo'];decision(zc,z['lines'][0]['unitFen']);receipt(zc,zl,zp,1,'MIXLOT')
query("INSERT INTO cocoflash_mock_after_sale_receipt(after_sale_no,line_id,parcel_id,boxes,lot,result) VALUES ('"+zc+"','"+zl+"','"+zp+"',1,'MIXLOT','ACCEPTED')")
zr=refresh(zc);assert zr['state']=='WAIT_RETURN' and '多个收货来源' in detail(zc)['receiptReason'] and detail(zc)['receiptHash'] and cnt(zc)==0
# Legacy receipt with no actual source SKU cannot be treated as a verified original item.
w=order_with_parcels(1,[(0,[('LEGLOT',1)])]);wn=w['orderNo'];wl=w['lines'][0]['lineId'];wp='receipt-'+wn+'-0';wc=ok(apply(w,wp,1),'legacy source')['afterSaleNo'];decision(wc,w['lines'][0]['unitFen'])
query("INSERT INTO cocoflash_mock_after_sale_receipt(after_sale_no,line_id,parcel_id,boxes,lot,result) VALUES ('"+wc+"','"+wl+"','"+wp+"',1,'LEGLOT','ACCEPTED')")
wr=refresh(wc);assert wr['state']=='WAIT_RETURN' and '规格来源缺失' in detail(wc)['receiptReason'] and cnt(wc)==0
# Even a trusted quantity decision cannot turn another SKU into the original item.
v=order_with_parcels(1,[(0,[('SKULOT',1)])]);vn=v['orderNo'];vl=v['lines'][0]['lineId'];vp='receipt-'+vn+'-0';vc=ok(apply(v,vp,1),'wrong SKU')['afterSaleNo'];decision(vc,v['lines'][0]['unitFen'])
query("INSERT INTO cocoflash_mock_return_receipt_item(after_sale_no,line_id,parcel_id,erp_instance,erp_sku_id,boxes,lot,result) VALUES ('"+vc+"','"+vl+"','"+vp+"','local-synthetic','OTHER-SKU',1,'SKULOT','ACCEPTED')")
vr=refresh(vc);assert vr['state']=='WAIT_RETURN' and '规格与原单不符' in detail(vc)['receiptReason'] and not detail(vc)['canResolveReceipt'] and cnt(vc)==0
resolution(vc,detail(vc)['receiptHash'],vl,vp,1,v['lines'][0]['unitFen'],expect_ok=False);assert refresh(vc)['state']=='WAIT_RETURN' and cnt(vc)==0
# Refused refund releases the claim, but its already received physical box is still counted.
u=order_with_parcels(1,[(0,[('HISTLOT',1)])]);un=u['orderNo'];ul=u['lines'][0]['lineId'];up='receipt-'+un+'-0';uc=ok(apply(u,up,1),'first physical receipt')['afterSaleNo'];receipt(uc,ul,up,1,'HISTLOT')
review(uc,'DECLINED',0,'declined')
assert refresh(uc)['state']=='DECLINED'
uc2=ok(apply(u,up,1),'second claim')['afterSaleNo'];decision(uc2,u['lines'][0]['unitFen']);receipt(uc2,ul,up,1,'HISTLOT');ur=refresh(uc2);assert ur['state']=='WAIT_RETURN' and '累计收货超量' in detail(uc2)['receiptReason'] and cnt(uc2)==0
# An unsubstantiated terminal state cannot release an unreceived claim.
f=order_with_parcels(1,[(0,[('FAILLOT',1)])]);fn=f['orderNo'];fp='receipt-'+fn+'-0';fc=ok(apply(f,fp,1),'failed reservation')['afterSaleNo']
decision(fc,f['lines'][0]['unitFen']);query("UPDATE cocoflash_after_sale SET state='REFUND_FAILED' WHERE after_sale_no='"+fc+"'")
unverified=refresh(fc)
assert unverified['state']=='REFUND_PENDING' and unverified['refund'] is None and '待核实' in unverified['refundReason'] and cnt(fc)==0
assert call(STAFF+'refund','POST',{'orderNo':fn,'afterSaleNo':fc,'approvedFen':f['lines'][0]['unitFen']},admin).get('code')!=0 and cnt(fc)==0, 'unproven failure authorized issuance'
assert apply(f,fp,1).get('code')!=0, 'unproven failure released reserved boxes'
assert cnt(fc)==0
# A separate ordinary refund has durable staff authorization and an actual matching failure.
g=order_with_parcels(1,[]);gn=g['orderNo'];gl=g['lines'][0]['lineId'];gu=g['lines'][0]['unitFen']
def manual_apply(key):return call(api+'apply','POST',{'orderNo':gn,'requestKey':key,'requestedRemedy':'REFUND_ONLY','reasonCode':'QUALITY','details':'synthetic failure','lines':[{'lineId':gl,'boxes':1}]},member)
gc=ok(manual_apply('manual-failure-'+uuid.uuid4().hex),'manual failure')['afterSaleNo']
review(gc,'REFUND_ONLY',gu)
fault.write_text('REFUND_UNAVAILABLE')
try:
 pending=issue(gc,gu);assert pending['state']=='REFUND_PENDING' and cnt(gc)==0
 assert manual_apply('unavailable-'+uuid.uuid4().hex).get('code')!=0, 'unavailable result released boxes'
finally:fault.write_text('OK')
rid=detail(gc)['refundNo'];assert len(rid)==32 and all(c in '0123456789abcdef' for c in rid)
query("INSERT INTO cocoflash_mock_refund(order_no,refund_no,purpose,transaction_id,amount_fen,state,completed_at) SELECT order_no,'"+rid+"','AFTER_SALE:"+gc+"',transaction_id,"+str(gu)+",'FAILED',NOW(3) FROM cocoflash_mock_wechat_trade WHERE order_no='"+gn+"'")
# A different refund number is not proof for this case; prevent a new mock issue while absent.
fault.write_text('REFUND_UNAVAILABLE')
try:
 query("UPDATE cocoflash_mock_refund SET refund_no='eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee' WHERE refund_no='"+rid+"'")
 assert refresh(gc)['state']=='REFUND_PENDING' and manual_apply('wrong-refund-'+uuid.uuid4().hex).get('code')!=0
 query("UPDATE cocoflash_mock_refund SET refund_no='"+rid+"' WHERE refund_no='eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee'")
finally:fault.write_text('OK')
# Each wrong fact is read independently and cannot become the case's failure proof.
for assignment in ["order_no='999999'", "purpose='AFTER_SALE:unrelated'", "transaction_id='ffffffffffffffffffffffffffffffff'", "amount_fen="+str(gu+1), "completed_at=NULL", "completed_at=DATE_ADD(NOW(3),INTERVAL 1 DAY)"]:
 query("UPDATE cocoflash_mock_refund SET "+assignment+" WHERE refund_no='"+rid+"'")
 assert refresh(gc)['state']=='REFUND_PENDING', 'mismatched merchant result was treated as a definitive failure'
 assert manual_apply('bad-failure-'+uuid.uuid4().hex).get('code')!=0, 'mismatched failure released boxes'
 assert query("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE refund_no='"+rid+"'")=='1'
 query("UPDATE cocoflash_mock_refund r JOIN cocoflash_mock_wechat_trade t ON t.order_no='"+gn+"' SET r.order_no=t.order_no,r.purpose='AFTER_SALE:"+gc+"',r.transaction_id=t.transaction_id,r.amount_fen="+str(gu)+",r.completed_at=NOW(3) WHERE r.refund_no='"+rid+"'")
assert query("SELECT COUNT(*) FROM cocoflash_mock_refund r JOIN cocoflash_after_sale a ON a.refund_no=r.refund_no JOIN cocoflash_mock_wechat_trade t ON t.order_no=r.order_no WHERE r.refund_no='"+rid+"' AND r.completed_at>a.refund_requested_at AND r.completed_at>t.paid_at AND r.completed_at<=NOW(3)")=='1', 'manual failure fixture chronology invalid'
assert refresh(gc)['state']=='REFUND_FAILED', 'matching merchant failure not recognized'
assert issue(gc,gu)['state']=='REFUND_FAILED' and cnt(gc)==1, 'failed original replay changed result or paid again'
query("UPDATE cocoflash_mock_refund SET state='SUCCESS' WHERE refund_no='"+rid+"'")
try:
 assert detail(gc)['decision']['status']=='VERIFY' and cnt(gc)==1, 'contrary terminal result not withheld'
finally:query("UPDATE cocoflash_mock_refund SET state='FAILED' WHERE refund_no='"+rid+"'")

assert ok(manual_apply('valid-retry-'+uuid.uuid4().hex),'new application after matching failure')['state']=='WAIT_STAFF'
assert query("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE refund_no='"+rid+"'")=='1'
# A confirmed automatic pre-shipment release remains outside later signed parcels.
pre=order_with_parcels(3,[]);pre_no=pre['orderNo'];pre_line=pre['lines'][0]['lineId'];pre_unit=pre['lines'][0]['unitFen']
pre_handoff=query("SELECT handoff_no FROM cocoflash_mock_handoff WHERE order_no='"+pre_no+"'")
query("INSERT INTO cocoflash_mock_retail_source(order_no,line_id,erp_instance,erp_sku_id,handoff_no,boxes,in_stock,resellable,read_complete,stop_available) SELECT order_no,order_line_id,erp_instance,erp_sku_id,'"+pre_handoff+"',requested_boxes,1,1,1,1 FROM cocoflash_mock_sale_line WHERE order_no='"+pre_no+"'")
query("UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(NOW(3),INTERVAL 30 SECOND) WHERE order_no='"+pre_no+"'")
pre_case=ok(call(api+'apply','POST',{'orderNo':pre_no,'requestKey':'capacity-stop-'+uuid.uuid4().hex,'requestedRemedy':'REFUND_ONLY','reasonCode':'PERSONAL','details':'synthetic stop','lines':[{'lineId':pre_line,'boxes':1}]},member),'pre-shipment auto')['afterSaleNo']
assert wait_auto(pre_case,'REFUNDED')['state']=='REFUNDED' and cnt(pre_case)==1, 'automatic original did not settle'
assert query("SELECT COUNT(*) FROM cocoflash_mock_retail_stop WHERE after_sale_no='"+pre_case+"' AND order_no='"+pre_no+"' AND line_id='"+pre_line+"' AND boxes=1 AND outcome='STOPPED_RELEASED'")=='1'
query("UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(NOW(3),INTERVAL 120 SECOND) WHERE order_no='"+pre_no+"'")
pre_parcel='capacity-stop-'+pre_no
query("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at,signed_at) VALUES ('"+pre_parcel+"','"+pre_no+"','"+pre_handoff+"','TEST','TRACK"+pre_no+"',NOW(3),NOW(3),NOW(3))")
query("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) VALUES ('"+pre_parcel+"','"+pre_line+"','local-synthetic','TEST-A01',2,'STOPLOT')")
def pre_request():
 return call(api+'apply','POST',{'orderNo':pre_no,'requestKey':'capacity-stop-return-'+uuid.uuid4().hex,'requestedRemedy':'RETURN_REFUND','reasonCode':'QUALITY','details':'synthetic','lines':[{'lineId':pre_line,'parcelId':pre_parcel,'boxes':2}]},member)
# Preserve every source field exactly.  The shipment reader retains proven parcel
# timestamps, so the chronology control changes only the stop time.
pre_stop_time=query("SELECT DATE_FORMAT(created_at,'%Y-%m-%d %H:%i:%s.%f') FROM cocoflash_mock_retail_stop WHERE after_sale_no='"+pre_case+"'")
assert len(pre_stop_time)==26 and pre_stop_time[4]=='-' and pre_stop_time[19]=='.', 'stop timestamp fixture invalid'
pre_original=detail(pre_case)
assert pre_original['state']=='REFUNDED' and pre_original['refund']['state']=='SUCCESS' and cnt(pre_case)==1
pre_fingerprint_sql=("SELECT SHA2(CONCAT_WS('|',s.outcome,s.boxes,DATE_FORMAT(s.created_at,'%Y-%m-%d %H:%i:%s.%f'),l.released_boxes,c.state,HEX(r.erp_sku_id),DATE_FORMAT(p.dispatched_at,'%Y-%m-%d %H:%i:%s.%f'),DATE_FORMAT(p.picked_up_at,'%Y-%m-%d %H:%i:%s.%f'),DATE_FORMAT(p.signed_at,'%Y-%m-%d %H:%i:%s.%f')),256) FROM cocoflash_mock_retail_stop s JOIN cocoflash_mock_sale_line l ON l.order_no=s.order_no AND l.order_line_id=s.line_id JOIN cocoflash_retail_auto_claim c ON c.after_sale_no=s.after_sale_no JOIN cocoflash_mock_retail_source r ON r.order_no=s.order_no AND r.line_id=s.line_id JOIN cocoflash_mock_parcel p ON p.order_no=s.order_no WHERE s.after_sale_no='"+pre_case+"' AND p.parcel_id='"+pre_parcel+"'")
pre_baseline=query(pre_fingerprint_sql);assert len(pre_baseline)==64, 'mixed receipt source fixture missing'
controls=[
 ('stop outcome',"UPDATE cocoflash_mock_retail_stop SET outcome='INTERCEPT_PENDING' WHERE after_sale_no='"+pre_case+"'", "UPDATE cocoflash_mock_retail_stop SET outcome='STOPPED_RELEASED' WHERE after_sale_no='"+pre_case+"'", "SELECT outcome='INTERCEPT_PENDING' FROM cocoflash_mock_retail_stop WHERE after_sale_no='"+pre_case+"'"),
 ('released quantity',"UPDATE cocoflash_mock_sale_line SET released_boxes=0 WHERE order_no='"+pre_no+"'", "UPDATE cocoflash_mock_sale_line SET released_boxes=1 WHERE order_no='"+pre_no+"'", "SELECT released_boxes=0 FROM cocoflash_mock_sale_line WHERE order_no='"+pre_no+"'"),
 ('automatic claim',"UPDATE cocoflash_retail_auto_claim SET state='IN_FLIGHT' WHERE after_sale_no='"+pre_case+"'", "UPDATE cocoflash_retail_auto_claim SET state='SUCCESS' WHERE after_sale_no='"+pre_case+"'", "SELECT state='IN_FLIGHT' FROM cocoflash_retail_auto_claim WHERE after_sale_no='"+pre_case+"'"),
 ('source identity',"UPDATE cocoflash_mock_retail_source SET erp_sku_id='OTHER' WHERE order_no='"+pre_no+"'", "UPDATE cocoflash_mock_retail_source SET erp_sku_id='TEST-A01' WHERE order_no='"+pre_no+"'", "SELECT erp_sku_id='OTHER' FROM cocoflash_mock_retail_source WHERE order_no='"+pre_no+"'"),
 ('stop after dispatch',"UPDATE cocoflash_mock_retail_stop SET created_at=(SELECT DATE_ADD(dispatched_at,INTERVAL 1 SECOND) FROM cocoflash_mock_parcel WHERE parcel_id='"+pre_parcel+"') WHERE after_sale_no='"+pre_case+"'", "UPDATE cocoflash_mock_retail_stop SET created_at='"+pre_stop_time+"' WHERE after_sale_no='"+pre_case+"'", "SELECT s.created_at>p.dispatched_at FROM cocoflash_mock_retail_stop s JOIN cocoflash_mock_parcel p ON p.order_no=s.order_no WHERE s.after_sale_no='"+pre_case+"' AND p.parcel_id='"+pre_parcel+"'")]
for label,mutate,restore,witness in controls:
 query(mutate)
 try:
  assert query(witness)=='1' and query(pre_fingerprint_sql)!=pre_baseline, label+' mutation did not take effect'
  rejected=pre_request()
  assert rejected.get('code')==422 and rejected.get('msg')=='包裹尚未签收或可申请盒数不足', label+' failed for an unrelated reason: '+str((rejected.get('code'),rejected.get('msg')))
  assert cnt(pre_case)==1, label+' changed original merchant count'
 finally:query(restore)
 assert query(pre_fingerprint_sql)==pre_baseline, label+' did not restore the exact original source facts'
 restored=detail(pre_case)
 assert restored['state']=='REFUNDED' and restored['refund']==pre_original['refund'] and restored['refundNo']==pre_original['refundNo'] and restored['events']==pre_original['events'] and cnt(pre_case)==1, label+' changed original outcome or audit'
pre_return=ok(pre_request(),'confirmed stopped box excluded from later parcel')['afterSaleNo']
assert cnt(pre_case)==1 and refresh(pre_case)['state']=='REFUNDED', 'prior automatic result changed'
decision(pre_return,2*pre_unit);receipt(pre_return,pre_line,pre_parcel,2,'STOPLOT')
assert settle(pre_return,2*pre_unit)['state']=='REFUNDED' and cnt(pre_return)==1, 'later shipped parcel could not settle'

# Same-original capacity remains conservative when an older return becomes disputed.
def capacity_order(boxes=2):
 return order_with_parcels(boxes,[(0,[('CAPA',2)])]+([(0,[('CAPB',boxes-2)])] if boxes>2 else []))
def capacity_initial(o,full=False):
 number=o['orderNo'];line=o['lines'][0]['lineId'];unit=o['lines'][0]['unitFen'];parcel='receipt-'+number+'-0'
 case=ok(apply(o,parcel,2),'capacity original')['afterSaleNo'];decision(case,2*unit);receipt(case,line,parcel,2 if full else 1,'CAPA');refresh(case)
 if not full:resolution(case,detail(case)['receiptHash'],line,parcel,1,unit)
 view=detail(case);assert view['receiptVerified'] and view['activeReceiptEventId']
 return case,view,unit,parcel
for kind in ('moneyOnly','verifiedFailure','fullVerifiedFailure','amendedFailure','tamperedFailure'):
 o=capacity_order();no2=o['orderNo'];unit2=o['lines'][0]['unitFen'];parcel2='receipt-'+no2+'-0'
 if kind=='moneyOnly':
  case=ok(call(api+'apply','POST',{'orderNo':no2,'requestKey':'capacity-'+uuid.uuid4().hex,'requestedRemedy':'REFUND_ONLY','reasonCode':'QUALITY','details':'synthetic','lines':[{'lineId':o['lines'][0]['lineId'],'boxes':2}]},member),'money-only failure')['afterSaleNo'];review(case,'REFUND_ONLY',2*unit2);initial=detail(case)
 else:case,initial,_,_=capacity_initial(o,kind=='fullVerifiedFailure')
 amount=initial['approvedFen'];event=initial['activeReceiptEventId']
 fault.write_text('REFUND_UNAVAILABLE')
 try:assert issue(case,amount,event)['state']=='REFUND_PENDING'
 finally:fault.write_text('OK')
 rid=initial['refundNo'];query("INSERT INTO cocoflash_mock_refund(order_no,refund_no,purpose,transaction_id,amount_fen,state,completed_at) SELECT order_no,'"+rid+"','AFTER_SALE:"+case+"',transaction_id,"+str(amount)+",'FAILED',NOW(3) FROM cocoflash_mock_wechat_trade WHERE order_no='"+no2+"'")
 assert refresh(case)['state']=='REFUND_FAILED'
 if kind=='amendedFailure':query("UPDATE cocoflash_mock_return_receipt_item SET boxes=2 WHERE after_sale_no='"+case+"'")
 if kind=='tamperedFailure':query("UPDATE cocoflash_after_sale_event SET receipt_boxes=2 WHERE id="+event)
 staff_view=detail(case);buyer_view=ok(call(api+'detail?afterSaleNo='+case,token=member),'capacity buyer detail');bad=kind in ('amendedFailure','tamperedFailure')
 assert buyer_view['state']=='REFUND_FAILED' and buyer_view['refund']['state']=='FAILED' and cnt(case)==1, kind+' lost genuine failed payment'
 assert buyer_view['lines'][0]['occupiedBoxes']==staff_view['lines'][0]['occupiedBoxes']==(2 if bad else 0), kind+' incorrect occupied quantity'
 if kind=='fullVerifiedFailure':assert buyer_view['receiptVerified'] is True and buyer_view['lines'][0]['effectiveBoxes'] is None, 'verified full failure lost physical evidence'
 trial=call(api+'apply','POST',{'orderNo':no2,'requestKey':'capacity-reapply-'+uuid.uuid4().hex,'requestedRemedy':'REFUND_ONLY','reasonCode':'QUALITY','details':'synthetic','lines':[{'lineId':o['lines'][0]['lineId'],'boxes':2}]},member)
 assert (trial.get('code')!=0)==bad, kind+' wrongly released physical capacity'
for stage in ('clean','review','issue','replay','booked','settled'):
 o=capacity_order();no2=o['orderNo'];a,original,unit2,parcel2=capacity_initial(o);assert issue(a,unit2,original['activeReceiptEventId'])['state']=='REFUNDED'
 b=ok(call(api+'apply','POST',{'orderNo':no2,'requestKey':'capacity-sibling-'+uuid.uuid4().hex,'requestedRemedy':'REFUND_ONLY','reasonCode':'QUALITY','details':'synthetic','lines':[{'lineId':o['lines'][0]['lineId'],'parcelId':parcel2,'boxes':1}]},member),'capacity sibling')['afterSaleNo']
 if stage!='review':review(b,'REFUND_ONLY',unit2)
 if stage in ('replay','booked','settled'):
  fault.write_text({'replay':'REFUND_UNAVAILABLE','booked':'AFTER_REFUND_COMMIT','settled':'OK'}[stage])
  try:issue(b,unit2)
  finally:fault.write_text('OK')
 original_count=cnt(b)
 if stage!='clean':query("UPDATE cocoflash_mock_return_receipt_item SET boxes=2 WHERE after_sale_no='"+a+"'")
 before=detail(b);events_before=len(before['events']);after_read=detail(b)
 assert len(after_read['events'])==events_before, stage+' neutral detail read wrote audit'
 assert detail(a)['refund']['state']=='SUCCESS' and cnt(a)==1, stage+' lost earlier payment'
 if stage=='review':
  assert before['canDeclineOnly'] is True and '待核实' in before['reviewBlockedReason'], 'decline-only capacity signal missing'
  body={'orderNo':no2,'afterSaleNo':b,'decision':'REFUND_ONLY','reason':'local decision','approvedFen':unit2,'returnAddress':''}
  with ThreadPoolExecutor(max_workers=2) as pool:results=list(pool.map(lambda _:call(STAFF+'review','POST',body,admin),range(2)))
  assert all(x.get('code')!=0 for x in results) and cnt(b)==0, 'racing approvals exceeded capacity'
  assert review(b,'DECLINED',0)['state']=='DECLINED', 'safe refusal was blocked'
 elif stage=='issue':
  assert '待核实' in before['reviewBlockedReason'] and '可拒绝申请' not in before['reviewBlockedReason'] and before['canDeclineOnly'] is False
  assert call(STAFF+'refund','POST',{'orderNo':no2,'afterSaleNo':b,'approvedFen':unit2},admin).get('code')!=0 and cnt(b)==0, 'issue exceeded corrected capacity'
  query("UPDATE cocoflash_mock_return_receipt_item SET boxes=1 WHERE after_sale_no='"+a+"'")
  assert detail(b)['reviewBlockedReason'] is None and issue(b,unit2)['state']=='REFUNDED' and cnt(b)==1, 'restored original failed legitimate issue'
 elif stage=='replay':
  assert refresh(b)['state']=='REFUND_PENDING' and cnt(b)==0, 'unbooked recovery exceeded corrected capacity'
  pending_detail=detail(b);assert pending_detail['canDeclineOnly'] is False and '可拒绝申请' not in pending_detail['reviewBlockedReason'], 'pending case advertised refusal'
  query("UPDATE cocoflash_mock_return_receipt_item SET boxes=1 WHERE after_sale_no='"+a+"'")
  assert refresh(b)['state']=='REFUND_PENDING' and staff_refresh(b)['state']=='REFUND_PENDING' and cnt(b)==0, 'lookup sent the pending refund'
  assert issue(b,unit2)['state']=='REFUNDED' and cnt(b)==1, 'restored original failed legitimate recovery'
 elif stage=='clean':assert issue(b,unit2)['state']=='REFUNDED' and cnt(b)==1
 else:
  settled=refresh(b);assert settled['state']=='REFUNDED' and settled['refund']['state']=='SUCCESS' and cnt(b)==original_count==1, stage+' lost existing merchant result'
# A previously admitted automatic stop must not move stock or pay after capacity becomes disputed.
o=capacity_order();no2=o['orderNo'];a,original,unit2,parcel2=capacity_initial(o);issue(a,unit2,original['activeReceiptEventId'])
b=ok(call(api+'apply','POST',{'orderNo':no2,'requestKey':'capacity-auto-'+uuid.uuid4().hex,'requestedRemedy':'REFUND_ONLY','reasonCode':'QUALITY','details':'synthetic','lines':[{'lineId':o['lines'][0]['lineId'],'boxes':1}]},member),'automatic capacity sibling')['afterSaleNo']
query("INSERT INTO cocoflash_retail_auto_claim(after_sale_no,tenant_id,member_id,application_month,rule_name,state,created_at,updated_at) SELECT after_sale_no,tenant_id,member_id,DATE_FORMAT(NOW(),'%Y-%m'),'WITHIN_60','IN_FLIGHT',NOW(3),NOW(3) FROM cocoflash_after_sale WHERE after_sale_no='"+b+"'")
query("UPDATE cocoflash_mock_return_receipt_item SET boxes=2 WHERE after_sale_no='"+a+"'")
query("UPDATE cocoflash_after_sale SET state='AUTO_STOP_PENDING' WHERE after_sale_no='"+b+"'")
automatic=refresh(b);assert automatic['state']=='AUTO_STOP_PENDING' and cnt(b)==0 and query("SELECT COUNT(*) FROM cocoflash_mock_retail_stop WHERE after_sale_no='"+b+"'")=='0', 'disputed capacity triggered automatic stop or payment'
assert '待核实' in detail(b)['reviewBlockedReason']
# Parcel-specific ceiling must hold even when the order-wide sum is valid.
for placement in ('same','other','unassigned'):
 o=capacity_order(3);no2=o['orderNo'];a,original,unit2,parcel2=capacity_initial(o);issue(a,unit2,original['activeReceiptEventId'])
 line=o['lines'][0]['lineId'];chosen=parcel2 if placement=='same' else 'receipt-'+no2+'-1' if placement=='other' else None
 data={'orderNo':no2,'requestKey':'capacity-parcel-'+uuid.uuid4().hex,'requestedRemedy':'REFUND_ONLY','reasonCode':'QUALITY','details':'synthetic','lines':[{'lineId':line,'boxes':1}]}
 if chosen is not None:data['lines'][0]['parcelId']=chosen
 b=ok(call(api+'apply','POST',data,member),'parcel capacity sibling')['afterSaleNo'];query("UPDATE cocoflash_mock_return_receipt_item SET boxes=2 WHERE after_sale_no='"+a+"'")
 body={'orderNo':no2,'afterSaleNo':b,'decision':'REFUND_ONLY','reason':'local decision','approvedFen':unit2,'returnAddress':''}
 result=call(STAFF+'review','POST',body,admin)
 if placement=='other':assert result.get('code')==0 and issue(b,unit2)['state']=='REFUNDED' and cnt(b)==1, 'independent parcel incorrectly held'
 else:
  assert result.get('code')!=0 and cnt(b)==0 and detail(b)['canDeclineOnly'] is True, placement+' parcel exceeded safely provable capacity'
  query("UPDATE cocoflash_mock_return_receipt_item SET boxes=1 WHERE after_sale_no='"+a+"'")
  assert call(STAFF+'review','POST',body,admin).get('code')==0 and issue(b,unit2)['state']=='REFUNDED', placement+' restoration failed'

# An artificial waiting label cannot erase a durable earlier decision or issue.
query("UPDATE cocoflash_mock_inventory SET available_boxes=180 WHERE erp_instance='local-synthetic' AND erp_sku_id='TEST-A01'")
for mode in ('clean_decline','clean_review','legacy_clean','duplicate','event_request','event_review','field_only','reason_only','partial_approval','auto_claim','auto_stop','projection_only','reviewed','issued_wait','issued_erp','replace_return','issued_booked'):
 w=order_with_parcels(2,[]);wn=w['orderNo'];wl=w['lines'][0]['lineId'];wu=w['lines'][0]['unitFen']
 def waiting_application():
  return call(api+'apply','POST',{'orderNo':wn,'requestKey':'waiting-history-'+uuid.uuid4().hex,'requestedRemedy':'REFUND_ONLY','reasonCode':'QUALITY','details':'synthetic','lines':[{'lineId':wl,'boxes':2}]},member)
 wc=ok(waiting_application(),'waiting history original')['afterSaleNo'];before=detail(wc);assert before['state']=='WAIT_STAFF' and before['reviewBlockedReason'] is None and before['canDeclineOnly'] is False
 if mode in ('duplicate','reviewed','issued_wait','issued_erp','replace_return','issued_booked'):
  assert review(wc,'REFUND_ONLY',2*wu)['state']=='READY_REFUND'
 if mode in ('issued_wait','issued_erp','replace_return'):
  fault.write_text('REFUND_UNAVAILABLE')
  try:assert issue(wc,2*wu)['state']=='REFUND_PENDING' and cnt(wc)==0
  finally:fault.write_text('OK')
 if mode=='issued_booked':assert issue(wc,2*wu)['state']=='REFUNDED' and cnt(wc)==1
 if mode=='event_request':query("INSERT INTO cocoflash_after_sale_event(after_sale_no,action,actor_id,amount_fen,created_at) VALUES ('"+wc+"','REFUND_REQUEST',99,"+str(2*wu)+",NOW(3))")
 if mode=='event_review':query("INSERT INTO cocoflash_after_sale_event(after_sale_no,action,actor_id,reason,amount_fen,created_at) VALUES ('"+wc+"','REVIEW_REFUND_ONLY',99,'synthetic',"+str(2*wu)+",NOW(3))")
 if mode=='field_only':query("UPDATE cocoflash_after_sale SET reviewed_at=NOW(3) WHERE after_sale_no='"+wc+"'")
 if mode=='partial_approval':query("UPDATE cocoflash_after_sale SET approved_fen=1 WHERE after_sale_no='"+wc+"'")
 if mode=='reason_only':query("UPDATE cocoflash_after_sale SET refund_reason='synthetic review needed' WHERE after_sale_no='"+wc+"'")
 if mode=='auto_claim':query("INSERT INTO cocoflash_retail_auto_claim(after_sale_no,tenant_id,member_id,application_month,rule_name,state,created_at,updated_at) SELECT after_sale_no,tenant_id,member_id,DATE_FORMAT(NOW(),'%Y-%m'),'WITHIN_60','IN_FLIGHT',NOW(3),NOW(3) FROM cocoflash_after_sale WHERE after_sale_no='"+wc+"'")
 if mode=='auto_stop':query("INSERT INTO cocoflash_mock_retail_stop(after_sale_no,order_no,line_id,boxes,outcome,created_at) VALUES ('"+wc+"','"+wn+"','"+wl+"',2,'INTERCEPT_PENDING',NOW(3))")
 if mode=='projection_only':query("INSERT INTO cocoflash_return_effective_line(after_sale_no,line_id,parcel_id,boxes) VALUES ('"+wc+"','"+wl+"','',1)")
 if mode in ('legacy_clean','issued_erp'):query("UPDATE cocoflash_after_sale SET state='WAIT_ERP' WHERE after_sale_no='"+wc+"'")
 if mode in ('reviewed','issued_wait','replace_return','issued_booked'):query("UPDATE cocoflash_after_sale SET state='WAIT_STAFF' WHERE after_sale_no='"+wc+"'")
 before=detail(wc);original_events=before['events'];original_no=before['refundNo']
 if mode=='duplicate':
  replay=review(wc,'REFUND_ONLY',2*wu);assert replay['state']=='READY_REFUND' and replay['events']==original_events and cnt(wc)==0, 'valid review replay was changed'
 elif mode in ('clean_decline','legacy_clean'):
  assert review(wc,'DECLINED',0)['state']=='DECLINED' and cnt(wc)==0, mode+' legitimate decline failed'
  assert ok(waiting_application(),mode+' released boxes')['state']=='WAIT_STAFF'
 elif mode=='clean_review':assert review(wc,'REFUND_ONLY',2*wu)['state']=='READY_REFUND' and cnt(wc)==0
 else:
  assert before['reviewBlockedReason'] and before['canDeclineOnly'] is False and before.get('waitingHistoryConflict') is True, mode+' missing blocked warning'
  expected_state='REFUND_PENDING' if mode in ('issued_wait','issued_erp','replace_return','issued_booked') else 'WAIT_STAFF'
  staff_state='REFUND_PENDING' if mode in ('event_request','auto_claim','auto_stop') else expected_state
  assert before['state']==staff_state, mode+' inaccurate staff projection'
  queue=ok(call(STAFF+'page?page=1&pageSize=20&state='+staff_state+'&keyword='+wc,token=admin),'waiting history queue')
  assert queue['total']==1 and queue['list'][0]['afterSaleNo']==wc and queue['list'][0]['state']==staff_state and queue['list'][0].get('waitingHistoryConflict') is True, mode+' queue contradicts detail'
  buyer=ok(call(api+'detail?afterSaleNo='+wc,token=member),'waiting history member')
  assert buyer['state']==expected_state and buyer['lines'][0]['occupiedBoxes']==2 and buyer['refundNo']==original_no and '待核实' in buyer['refundReason'] and 'waitingHistoryConflict' not in buyer, mode+' member lost original hold or warning'
  if mode in ('event_request','event_review','field_only','reason_only','auto_claim','auto_stop','projection_only'):assert buyer['approvedFen'] is None and buyer['approvedRemedy'] is None, mode+' invented an approval'
  if mode=='partial_approval':assert buyer['approvedFen']==1 and buyer['approvedRemedy'] is None, 'malformed original was silently changed'
  for choice in ('DECLINED','REFUND_ONLY','RETURN_REFUND'):
   body={'orderNo':wn,'afterSaleNo':wc,'decision':choice,'reason':'new decision','approvedFen':0 if choice=='DECLINED' else 2*wu,'returnAddress':'local return instructions' if choice=='RETURN_REFUND' else ''}
   assert call(STAFF+'review','POST',body,admin).get('code')!=0, mode+' allowed a replacement '+choice
  after=detail(wc);expected_rows=1 if mode=='issued_booked' else 0
  assert after['refundNo']==original_no and after['events']==original_events and cnt(wc)==expected_rows and waiting_application().get('code')!=0, mode+' replaced history or released boxes'
  refreshed=refresh(wc);assert refreshed['state']==expected_state and cnt(wc)==expected_rows, mode+' refresh changed the original result'
  if mode=='issued_booked':assert before['refund']['state']=='SUCCESS' and refreshed['refund']==before['refund'], 'booked merchant truth was lost'

# Earlier labels cannot erase an accepted local instruction or release its boxes.
query("UPDATE cocoflash_mock_inventory SET available_boxes=180 WHERE erp_instance='local-synthetic' AND erp_sku_id='TEST-A01'")
for label in ('READY_REFUND','WAIT_RETURN','DECLINED','EVENT_ONLY','ACTOR_ONLY','BOOKED'):
 order=order_with_parcels(2,[(0,[('HISTORY',2)])]);number=order['orderNo'];line=order['lines'][0]['lineId'];amount=2*order['lines'][0]['unitFen'];parcel='receipt-'+number+'-0'
 case=ok(apply(order,parcel,2),'recorded instruction case')['afterSaleNo']
 decision(case,amount);receipt(case,line,parcel,2,'HISTORY');refresh(case)
 initial=detail(case);event=initial['activeReceiptEventId'];assert event and initial['state']=='READY_REFUND'
 if label not in ('EVENT_ONLY','ACTOR_ONLY'):
  fault.write_text('OK' if label=='BOOKED' else 'REFUND_UNAVAILABLE')
  try:issue(case,amount,event)
  finally:fault.write_text('OK')
 elif label=='EVENT_ONLY':
  query("INSERT INTO cocoflash_after_sale_event(after_sale_no,action,actor_id,amount_fen,created_at) VALUES ('"+case+"','REFUND_REQUEST',99,"+str(amount)+",NOW(3))")
 else:query("UPDATE cocoflash_after_sale SET refund_actor=99 WHERE after_sale_no='"+case+"'")
 raw='READY_REFUND' if label in ('EVENT_ONLY','ACTOR_ONLY','BOOKED') else label
 query("UPDATE cocoflash_after_sale SET state='"+raw+"' WHERE after_sale_no='"+case+"'")
 stored=query("SELECT CONCAT_WS('|',state,COALESCE(refund_actor,''),COALESCE(refund_requested_at,''),refund_no) FROM cocoflash_after_sale WHERE after_sale_no='"+case+"'")
 view=detail(case);audit=view['events'];original_no=view['refundNo'];buyer=ok(call(api+'detail?afterSaleNo='+case,token=member),'recorded buyer')
 assert view['state']==buyer['state']=='REFUND_PENDING' and view.get('waitingHistoryConflict') is True and '待核实' in buyer['refundReason'], label+' conflict was hidden'
 assert buyer['lines'][0]['occupiedBoxes']==2 and buyer['refundNo']==original_no and 'waitingHistoryConflict' not in buyer, label+' lost customer hold or exposed staff field'
 assert view['canResolveReceipt'] is False and view['reviewBlockedReason'], label+' permitted receipt processing'
 for state in ('','WAIT_STAFF','WAIT_ERP','WAIT_RETURN','READY_REFUND','DECLINED','REFUND_PENDING','REFUNDED','REFUND_FAILED'):
  page=ok(call(STAFF+'page?page=1&pageSize=20&state='+state+'&keyword='+case,token=admin),'recorded queue')
  expected=state in ('','REFUND_PENDING')
  assert page['total']==int(expected), label+' wrong queue filter '+state
  if expected:assert page['list'][0]['state']=='REFUND_PENDING' and page['list'][0].get('waitingHistoryConflict') is True, label+' queue hid conflict'
 for choice in ('DECLINED','REFUND_ONLY','RETURN_REFUND'):
  body={'orderNo':number,'afterSaleNo':case,'decision':choice,'reason':'replacement','approvedFen':0 if choice=='DECLINED' else amount,'returnAddress':'return' if choice=='RETURN_REFUND' else ''}
  assert call(STAFF+'review','POST',body,admin).get('code')!=0, label+' replaced decision'
 assert call(STAFF+'refund','POST',{'orderNo':number,'afterSaleNo':case,'approvedFen':amount,'receiptEventId':event},admin).get('code')!=0, label+' accepted another instruction'
 assert call(api+'tracking','POST',{'afterSaleNo':case,'trackingNo':'TEST1234'},member).get('code')!=0, label+' changed tracking'
 resolution(case,view['receiptHash'],line,parcel,2,amount,False)
 assert refresh(case)['state']=='REFUND_PENDING' and staff_refresh(case)['state']=='REFUND_PENDING', label+' refresh changed state'
 after=detail(case);assert after['events']==audit and after['refundNo']==original_no and cnt(case)==int(label=='BOOKED'), label+' changed audit or merchant count'
 assert query("SELECT CONCAT_WS('|',state,COALESCE(refund_actor,''),COALESCE(refund_requested_at,''),refund_no) FROM cocoflash_after_sale WHERE after_sale_no='"+case+"'")==stored, label+' rewrote original fields'
 assert apply(order,parcel,2).get('code')!=0, label+' released reserved boxes'
 if label=='BOOKED':assert after['refund']['state']=='SUCCESS', 'booked payment evidence disappeared'

print('Return receipts: exact lot, wrong lot/SKU, stale approval, partial, parcel caps, multiple lots, mixed sources, unlinked resolution, physical history and replay passed')
