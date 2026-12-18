#!/usr/bin/env python3
"""Exercise ordinary original-line returns using only isolated merchant and ERP facts."""
import json
import os
import subprocess
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime, timedelta, timezone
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
    o=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':q['quoteId'],'submissionKey':'retail-rule-order-'+str(serial),'retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},member),'order')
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
def count(table,no):return int(query("SELECT COUNT(*) FROM %s WHERE after_sale_no='%s'"%(table,no)))
def wait_auto(case,state):
    deadline=time.monotonic()+25
    while time.monotonic()<deadline:
        result=refresh(case)
        if result['state']==state: return result
        time.sleep(.2)
    raise AssertionError('automatic recovery did not reach '+state+'; last='+str(result.get('state')))


# Early partial: one original line stopped, the other two boxes remain locked.
early,_=order(age=0)
query("UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(NOW(3),INTERVAL 30 SECOND) WHERE order_no='%s'"%early['orderNo'])
fault.write_text('REFUND_UNAVAILABLE')
a=apply(early,'retail-early-part-1',1);assert a['state']=='AUTO_STOP_PENDING'
age=float(query("SELECT TIMESTAMPDIFF(MICROSECOND,h.accepted_at,a.created_at)/1000000 FROM cocoflash_after_sale a JOIN cocoflash_mock_handoff h ON h.order_no=a.order_no WHERE a.after_sale_no='%s'"%a['afterSaleNo']))
assert 30<=age<=60, 'early partial application outside priority window'
assert apply(early,'retail-early-part-1',1)['afterSaleNo']==a['afterSaleNo']
fault.write_text('REFUND_UNAVAILABLE')
try:
    held=wait_auto(a,'REFUND_PENDING');assert held['refund'] is None
    assert held['automaticRefund']['ruleName']=='WITHIN_60' and held['automaticRefund']['state']=='IN_FLIGHT'
    assert len(held['fulfilmentActions'])==1 and held['fulfilmentActions'][0]['outcome']=='STOPPED_RELEASED'
    assert query("SELECT released_boxes FROM cocoflash_mock_sale_line WHERE order_no='%s'"%early['orderNo'])=='1'
    assert count('cocoflash_mock_retail_stop',a['afterSaleNo'])==1
finally:fault.write_text('OK')
assert wait_auto(a,'REFUNDED')['refund']['amountFen']==early['lines'][0]['unitFen']
assert count('cocoflash_mock_retail_stop',a['afterSaleNo'])==1
assert query("SELECT state FROM cocoflash_retail_auto_claim WHERE after_sale_no='%s'"%a['afterSaleNo'])=='SUCCESS'
# A shipment already dispatched in the priority window is intercepted, never added to stock.
sent,paid=order(boxes=1,age=0); no=sent['orderNo']; pid='sent-'+no
query("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at) VALUES ('%s','%s','%s','mock','sent-%s',NOW(3))"%(pid,no,paid['handoffNo'],no))
query("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) SELECT '%s',order_line_id,erp_instance,erp_sku_id,1,'lot' FROM cocoflash_mock_sale_line WHERE order_no='%s'"%(pid,no))
stock_before=query("SELECT available_boxes FROM cocoflash_mock_inventory WHERE erp_instance='local-synthetic' AND erp_sku_id='TEST-A01'")
query("UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(NOW(3),INTERVAL 30 SECOND) WHERE order_no='%s'"%no)
sent_case=apply(sent,'retail-sent-early-01',1)
age=float(query("SELECT TIMESTAMPDIFF(MICROSECOND,h.accepted_at,a.created_at)/1000000 FROM cocoflash_after_sale a JOIN cocoflash_mock_handoff h ON h.order_no=a.order_no WHERE a.after_sale_no='%s'"%sent_case['afterSaleNo']))
assert 30<=age<=60, 'sent application outside priority window'
sent_result=wait_auto(sent_case,'REFUNDED');assert sent_result['state']=='REFUNDED'
assert len(sent_result['fulfilmentActions'])==1 and sent_result['fulfilmentActions'][0]['outcome']=='INTERCEPT_PENDING'
assert query("SELECT outcome FROM cocoflash_mock_retail_stop WHERE after_sale_no='%s'"%sent_case['afterSaleNo'])=='INTERCEPT_PENDING'
assert query("SELECT available_boxes FROM cocoflash_mock_inventory WHERE erp_instance='local-synthetic' AND erp_sku_id='TEST-A01'")==stock_before
assert query("SELECT released_boxes FROM cocoflash_mock_sale_line WHERE order_no='%s'"%no)=='0'
late,_=order(age=61)
assert apply(late,'retail-late-part-01',1)['state']=='WAIT_STAFF'
unknown,_=order(source=False)
assert apply(unknown,'retail-unknown-001',3)['state']=='WAIT_STAFF'
unsellable,_=order(stock=False)
assert apply(unsellable,'retail-unsellable-1',3)['state']=='WAIT_STAFF'
# A printed label and planned rows are not a carrier pickup.
printed,paid=order()
no=printed['orderNo']; pid='planned-'+no
query("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,printed_at) VALUES ('%s','%s','%s',NOW(3))"%(pid,no,paid['handoffNo']))
query("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) SELECT '%s',order_line_id,erp_instance,erp_sku_id,requested_boxes,'planned' FROM cocoflash_mock_sale_line WHERE order_no='%s'"%(pid,no))
p=apply(printed,'retail-printed-001',3);assert p['state']=='AUTO_STOP_PENDING' and wait_auto(p,'REFUNDED')['state']=='REFUNDED'
# A carrier pickup is never a monthly automatic refund.
picked,paid=order()
no=picked['orderNo'];pid='pickup-'+no
query("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at) VALUES ('%s','%s','%s','mock','pickup-%s',NOW(3),NOW(3))"%(pid,no,paid['handoffNo'],no))
query("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) SELECT '%s',order_line_id,erp_instance,erp_sku_id,requested_boxes,'lot' FROM cocoflash_mock_sale_line WHERE order_no='%s'"%(pid,no))
assert apply(picked,'retail-pickup-0001',3)['state']=='WAIT_STAFF'
# Printed refund has consumed one; create the second and race for the third.
second,_=order(boxes=1);b=apply(second,'retail-month-two-01',1);assert b['state']=='AUTO_STOP_PENDING' and wait_auto(b,'REFUNDED')['state']=='REFUNDED'
x,_=order(boxes=1);y,_=order(boxes=1)
fault.write_text('REFUND_UNAVAILABLE')
with ThreadPoolExecutor(max_workers=2) as pool:
    race=list(pool.map(lambda args:apply(*args),[(x,'retail-month-race-x',1),(y,'retail-month-race-y',1)]))
assert sorted(a['state'] for a in race)==['AUTO_STOP_PENDING','WAIT_STAFF']
winning=next(a for a in race if a['state']=='AUTO_STOP_PENDING')
fault.write_text('REFUND_UNAVAILABLE')
try:
    assert wait_auto(winning,'REFUND_PENDING')['state']=='REFUND_PENDING'
    assert query("SELECT state FROM cocoflash_retail_auto_claim WHERE after_sale_no='%s'"%winning['afterSaleNo'])=='IN_FLIGHT'
finally:pass
# A definitive merchant failure releases precisely this reservation, never an unknown result.
wno=winning['orderNo']; rid=winning['refundNo']; wid=winning['afterSaleNo']
query("INSERT INTO cocoflash_mock_refund(order_no,refund_no,purpose,transaction_id,amount_fen,state,completed_at) SELECT order_no,'%s','AFTER_SALE:%s',transaction_id,%d,'FAILED',NOW(3) FROM cocoflash_mock_wechat_trade WHERE order_no='%s'"%(rid,wid,winning['reservedFen'],wno))
assert query("SELECT COUNT(*) FROM cocoflash_mock_refund r JOIN cocoflash_retail_auto_claim c ON r.refund_no='%s' AND c.after_sale_no='%s' JOIN cocoflash_mock_wechat_trade t ON t.order_no=r.order_no WHERE r.completed_at>c.created_at AND r.completed_at>t.paid_at AND r.completed_at<=NOW(3)"%(rid,wid))=='1', 'automatic failure fixture chronology invalid'
fault.write_text('OK')
assert wait_auto(winning,'REFUND_FAILED')['state']=='REFUND_FAILED' and refresh(winning)['state']=='REFUND_FAILED'
assert query("SELECT state FROM cocoflash_retail_auto_claim WHERE after_sale_no='%s'"%wid)=='FAILED'
failed_order=x if x['orderNo']==wno else y
assert apply(failed_order,'retail-failed-retry',1)['state']=='WAIT_STAFF'
replacement,_=order(boxes=1); c=apply(replacement,'retail-month-replace',1)
assert c['state']=='AUTO_STOP_PENDING' and wait_auto(c,'REFUNDED')['state']=='REFUNDED' and refresh(c)['state']=='REFUNDED'
assert query("SELECT COUNT(*) FROM cocoflash_retail_auto_claim WHERE tenant_id=1 AND member_id=9007 AND rule_name='MONTHLY_WHOLE' AND state IN ('IN_FLIGHT','SUCCESS')")=='3'
buyers={}
def procurement_quote(role):
    buyer,addr=buyers[role]
    boxes=12 if role=='WHOLESALE' else 1
    q=ok(call('/app-api/order/cocoflash/quote','POST',{'addressId':addr,'lines':[{'skuId':sku,'boxes':boxes}]},buyer),'procurement quote')
    assert q['snapshot']['role']==role and q['snapshot']['canSubmit']
    return q['quoteId']

def procurement_submit(role,quote_id,key):
    return ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':quote_id,'submissionKey':key,'retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},buyers[role][0]),'procurement order')

def procurement_order(role,key,signed):
    return pay_and_dispatch(role,procurement_submit(role,procurement_quote(role),key),signed)

def pay_and_dispatch(role,original,signed):
    buyer=buyers[role][0]
    pay=ok(call('/app-api/order/cocoflash/payment/prepare','POST',{'orderNo':original['orderNo']},buyer),'procurement prepare')
    paid=ok(call('/app-api/order/cocoflash/payment/mock-confirm','POST',{'orderNo':original['orderNo'],'requestId':pay['requestId']},buyer),'procurement payment')
    no=original['orderNo']; pid='procure-'+no
    query("INSERT INTO cocoflash_mock_shipment_job VALUES ('%s','%s',1)"%(no,paid['handoffNo']))
    times="NOW(3),NOW(3),NOW(3)" if signed else "DATE_SUB(NOW(3),INTERVAL 16 DAY),DATE_SUB(NOW(3),INTERVAL 15 DAY),NULL"
    query("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at,signed_at) VALUES ('%s','%s','%s','mock','way-%s',%s)"%(pid,no,paid['handoffNo'],no,times))
    query("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) SELECT '%s',order_line_id,erp_instance,erp_sku_id,requested_boxes,'lot' FROM cocoflash_mock_sale_line WHERE order_no='%s'"%(pid,no))
    return original,paid,pid

# Procurement roles follow ordinary signed-package quality review, even in the first minute.
for role,mobile in [('STORE',os.environ['QUOTE_MOBILE_2']),('WHOLESALE',os.environ['QUOTE_MOBILE_1'])]:
    buyer=login('/app-api/member/auth/login',{'mobile':mobile,'password':password})
    addr=ok(call('/app-api/address/list?page=1&limit=50',token=buyer),'procurement address')[0]['id']
    buyers[role]=(buyer,addr)
    original,paid,pid=procurement_order(role,'retail-procure-'+role,True)
    no=original['orderNo']
    if role=='WHOLESALE':
        # Reuse this paid original: seven boxes signed today, five signed eight days ago.
        expired='procure-expired-'+no
        query("UPDATE cocoflash_mock_parcel_line SET boxes=7 WHERE parcel_id='%s'"%pid)
        query("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at,signed_at) VALUES ('%s','%s','%s','mock','old-%s',DATE_SUB(NOW(3),INTERVAL 10 DAY),DATE_SUB(NOW(3),INTERVAL 9 DAY),DATE_SUB(NOW(3),INTERVAL 8 DAY))"%(expired,no,paid['handoffNo'],no))
        query("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) SELECT '%s',order_line_id,erp_instance,erp_sku_id,5,'lot' FROM cocoflash_mock_sale_line WHERE order_no='%s'"%(expired,no))
        assert query("SELECT CONCAT(COUNT(*),':',SUM(boxes)) FROM cocoflash_mock_parcel_line WHERE parcel_id IN ('%s','%s')"%(pid,expired))=='2:12', 'mixed parcel fixture does not contain twelve boxes'
        assert query("SELECT status FROM yshop_user WHERE tenant_id=1 AND id=(SELECT member_id FROM cocoflash_purchase_order WHERE order_no='%s')"%no)=='0', 'procurement member was not active before test'
        overview=ok(call(path+'overview?orderNo='+no,token=buyer),'mixed procurement overview')
        rows=overview['remaining']; line_id=original['lines'][0]['lineId']
        assert overview['canApply'] is True, 'valid procurement parcel unavailable'
        assert len(rows)==2, 'expired parcel appeared or valid parcel missing'
        cap=next(r for r in rows if r['parcelId']==''); selected=next(r for r in rows if r['parcelId']==pid)
        assert cap['lineId']==line_id and cap['boxes']==7 and cap['selectable'] is False, 'procurement total is not a seven-box nonselectable cap'
        assert selected['lineId']==line_id and selected['boxes']==7 and selected['selectable'] is True, 'valid procurement parcel unavailable or over cap'
        assert selected['signatureRequired'] is False and overview['procurementReturnDays']==7
        assert not any(r['parcelId']==expired for r in rows), 'expired procurement parcel selectable'
        assert call(path+'overview?orderNo='+no,token=member).get('code')!=0, 'another member read procurement overview'
        owner=query("SELECT member_id FROM cocoflash_purchase_order WHERE order_no='%s'"%no)
        assert owner.isdigit(), 'procurement member identifier missing'
        query("UPDATE yshop_user SET status=1 WHERE id="+owner+" AND tenant_id=1")
        try:
            assert query("SELECT status FROM yshop_user WHERE id="+owner+" AND tenant_id=1")=='1', 'member status fixture did not change'
            assert call(path+'overview?orderNo='+no,token=buyer).get('code')!=0, 'inactive member read procurement overview'
        finally:
            query("UPDATE yshop_user SET status=0 WHERE id="+owner+" AND tenant_id=1")
        assert ok(call(path+'overview?orderNo='+no,token=buyer),'restored member overview')['canApply'] is True, 'restored active member unavailable'
    body={'orderNo':no,'requestKey':'retail-role-'+role,'requestedRemedy':'REFUND_ONLY','reasonCode':'QUALITY','details':'local quality','lines':[{'lineId':original['lines'][0]['lineId'],'boxes':1,'parcelId':pid}]}
    a=ok(call(path+'apply','POST',body,buyer),'procurement application')
    assert a['state']=='WAIT_STAFF' and count('cocoflash_retail_auto_claim',a['afterSaleNo'])==0

# Change only the term. Even after restoring the rule, each original keeps its own days.
rule_path='/admin-api/order/cocoflash/rule'
staff='/admin-api/order/cocoflash/after-sales/'
reader=login('/admin-api/system/auth/login',{'username':os.environ['CATALOG_READ_USER'],'password':password})
rule=ok(call(rule_path,token=admin),'initial rule')
assert rule['procurementReturnDays']==7
def change_days(version,days,token=admin):
    return call(rule_path,'PUT',{'version':version,'wholesaleMinimum':rule['wholesaleMinimum'],
                                 'freightFen':rule['freightFen'],'procurementReturnDays':days},token)

old_quote=procurement_quote('STORE')
unpaid=procurement_submit('STORE',old_quote,'term-seven-store')
assert unpaid['state']=='WAIT_PAY' and unpaid['canPay'], 'old order not awaiting payment'
stale=procurement_quote('WHOLESALE')
assert change_days(rule['version'],14,reader)['code']!=0, 'read-only staff changed return days'
for bad in (0,-1,1.5):
    assert change_days(rule['version'],bad)['code']!=0, 'invalid return days accepted'
changed=ok(change_days(rule['version'],14),'set 14 days')
try:
    assert changed['version']==rule['version']+1 and changed['procurementReturnDays']==14
    assert change_days(rule['version'],8)['code']!=0, 'stale rule replaced current terms'
    assert procurement_submit('WHOLESALE',stale,'term-stale-quote')=={'code':'QUOTE_CHANGED_BEFORE_ORDER','orderCreated':False}
    replay=procurement_submit('STORE',old_quote,'term-seven-store')
    assert replay['state']=='WAIT_PAY' and replay['orderNo']==unpaid['orderNo'], 'rule change replaced unpaid order'
    old=pay_and_dispatch('STORE',replay,False)
    prior=ok(call(path+'overview?orderNo='+unpaid['orderNo'],token=buyers['STORE'][0]),'old order after payment')
    assert prior['procurementReturnDays']==7, 'payment applied the new term to the old order'
    new=procurement_order('WHOLESALE','term-fourteen-wholesale',False)
finally:
    restored=ok(change_days(changed['version'],7),'restore seven days')
    assert restored['procurementReturnDays']==7 and restored['version']==changed['version']+1

def signature_case(role,order,days):
    original,_,pid=order
    no=original['orderNo']; line=original['lines'][0]; buyer=buyers[role][0]
    overview=ok(call(path+'overview?orderNo='+no,token=buyer),'unsigned overview')
    assert overview['canApply'] and overview['procurementReturnDays']==days, 'original term changed'
    parcel=next(r for r in overview['remaining'] if r['parcelId']==pid)
    assert parcel['signatureRequired'] is True and parcel['selectable'] is True
    body={'orderNo':no,'requestKey':'term-quality-'+role,'requestedRemedy':'REFUND_ONLY',
          'reasonCode':'QUALITY','details':'local quality','lines':[{'lineId':line['lineId'],'boxes':line['boxes'],'parcelId':pid}]}
    personal={**body,'requestKey':'term-personal-'+role,'reasonCode':'PERSONAL','requestedRemedy':'RETURN_REFUND','sealed':True}
    assert call(path+'apply','POST',personal,buyer)['code']==422, 'non-quality procurement case accepted'
    china=timezone(timedelta(hours=8))
    before=datetime.now(china).date()
    case=ok(call(path+'apply','POST',body,buyer),'unsigned intake')
    after=datetime.now(china).date()
    repeat=ok(call(path+'apply','POST',body,buyer),'repeat intake')
    aid=case['afterSaleNo']
    assert repeat['afterSaleNo']==aid and repeat['createdAt']==case['createdAt'], 'duplicate intake moved original'
    assert call(path+'apply','POST',{**body,'requestKey':'term-overlap-'+role},buyer)['code']==422, 'reserved boxes reused'
    assert count('cocoflash_after_sale_line',aid)==1 and count('cocoflash_retail_auto_claim',aid)==0
    detail=ok(call(staff+'detail?afterSaleNo='+aid,token=admin),'pending proof')
    check,=detail['signatureChecks']
    assert check['status']=='PENDING' and check['parcelId']==pid and check['trackingNo']=='way-'+no
    submitted=date.fromisoformat(check['submittedDate'])
    assert before<=submitted<=after and check['returnDays']==days, 'wrong original date or term'
    decision=detail['decision']
    assert detail['state']=='WAIT_STAFF' and decision['status']=='VERIFY'
    assert set(decision['actions'])=={'CHECK','VERIFY_SIGNATURE'}, 'pending case offered a decision'
    assert case['decision']['actions']==['CHECK'], 'staff action shown to customer'
    return buyer,case,check,decision['version']

def blocked(case,version,pending):
    identity={'orderNo':case['orderNo'],'afterSaleNo':case['afterSaleNo']}
    for kind in (['DECLINED'] if pending else [])+['REFUND_ONLY','RETURN_REFUND']:
        body={**identity,'decision':kind,'reason':'local review','approvedFen':0 if kind=='DECLINED' else case['reservedFen'],
              'returnAddress':'local instructions' if kind=='RETURN_REFUND' else ''}
        assert call(staff+'review','POST',body,admin)['code']==400, 'unverified or expired decision accepted: '+kind
    issue={**identity,'approvedFen':case['reservedFen'],'decisionVersion':version}
    assert call(staff+'refund','POST',issue,admin)['code']==400, 'unverified or expired refund accepted'

first=signature_case('STORE',old,7)
second=signature_case('WHOLESALE',new,14)
signed=date.fromisoformat(second[2]['submittedDate'])-timedelta(days=14)
for (buyer,case,check,version),expected in [(first,'EXPIRED'),(second,'IN_TIME')]:
    aid=case['afterSaleNo']; no=case['orderNo']
    blocked(case,version,True)
    proof={'orderNo':no,'afterSaleNo':aid,'decisionVersion':version,'parcelId':check['parcelId'],
           'signedDate':signed.isoformat(),'proofType':'DELIVERY_RECORD','reason':'private-synthetic-signature-note'}
    verify=staff+'verify-signature'
    assert call(verify,'POST',proof,reader)['code']==403, 'staff without review permission verified signature'
    for bad in ({'signedDate':'2026-02-30'},{'signedDate':(signed+timedelta(days=15)).isoformat()},
                {'signedDate':(signed-timedelta(days=5)).isoformat()},{'parcelId':'procure-foreign'},
                {'decisionVersion':str(int(version)+1)},{'proofType':'UNKNOWN'},{'reason':''}):
        assert call(verify,'POST',{**proof,**bad},admin)['code']==400, 'accepted invalid proof field '+next(iter(bad))
    ok(call(verify,'POST',proof,admin),'verify signing date')
    audit_sql="SELECT actor_id,verified_at,decision_version FROM cocoflash_after_sale_signature WHERE after_sale_no='%s'"%aid
    audit=query(audit_sql)
    actor,verified,recorded=audit.split('\t')
    assert actor.isdigit() and int(actor)>0 and verified!='NULL' and recorded==str(version), 'missing verification audit'
    ok(call(verify,'POST',proof,admin),'identical proof replay')
    assert query(audit_sql)==audit and count('cocoflash_after_sale_event',aid)==0, 'replay changed proof or created a decision'
    assert call(verify,'POST',{**proof,'reason':'changed note'},admin)['code']==400, 'changed replay accepted'
    detail=ok(call(staff+'detail?afterSaleNo='+aid,token=admin),'verified proof')
    result,=detail['signatureChecks']
    assert result['signedDate']==proof['signedDate'] and result['submittedDate']==check['submittedDate']
    assert result['deadline']==(signed+timedelta(days=check['returnDays'])).isoformat() and result['status']==expected
    assert result['proofType']==proof['proofType'] and result['reason']==proof['reason']
    decision=detail['decision']
    assert int(decision['version'])>int(version) and detail['state']=='WAIT_STAFF' and detail['refund'] is None
    for route in ('detail?afterSaleNo='+aid,'overview?orderNo='+no,'list?orderNo='+no):
        public=ok(call(path+route,token=buyer),'buyer proof privacy')
        assert proof['reason'] not in json.dumps(public), 'private signature reason visible to customer'
    if expected=='EXPIRED':
        assert decision['status']=='VERIFY' and set(decision['actions'])=={'CHECK','REVIEW_DECLINE'}
        overwrite={**proof,'decisionVersion':decision['version'],'signedDate':check['submittedDate']}
        assert call(verify,'POST',overwrite,admin)['code']==400, 'expired proof overwritten'
        blocked(case,decision['version'],False)
    else:
        assert decision['status']=='PENDING_REVIEW' and set(decision['actions'])=={'CHECK','REVIEW_DECLINE','REVIEW_RETURN','REVIEW_REFUND'}
        review={'orderNo':no,'afterSaleNo':aid,'decision':'REFUND_ONLY','approvedFen':case['reservedFen'],'reason':'local review','returnAddress':''}
        assert ok(call(staff+'review','POST',review,admin),'inclusive cutoff review')['state']=='READY_REFUND'
    assert query("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE order_no='%s'"%no)=='0', 'signature or review issued money'

# A fresh 12-box original has no prior tracking snapshot. Bind all three four-box parcels.
original,_,known=procurement_order('WHOLESALE','mixed-signature-order',False)
no=original['orderNo']; line=original['lines'][0]
pending=['first-'+no,'second-'+no]
query("UPDATE cocoflash_mock_parcel_line SET boxes=4 WHERE parcel_id='%s'"%known)
for parcel in pending:
    query("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at) "
          "SELECT '%s',order_no,handoff_no,carrier,'way-%s',dispatched_at,picked_up_at FROM cocoflash_mock_parcel WHERE parcel_id='%s'"%(parcel,parcel,known))
    query("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) "
          "SELECT '%s',line_id,erp_instance,erp_sku_id,boxes,lot FROM cocoflash_mock_parcel_line WHERE parcel_id='%s'"%(parcel,known))
query("UPDATE cocoflash_mock_parcel SET signed_at=DATE_SUB(NOW(3),INTERVAL 2 DAY) WHERE parcel_id='%s'"%known)
body={'orderNo':no,'requestKey':'mixed-signature-claim','requestedRemedy':'REFUND_ONLY','reasonCode':'QUALITY',
      'details':'mixed quality','lines':[{'lineId':line['lineId'],'parcelId':p,'boxes':4} for p in [known,*pending]]}
case=ok(call(path+'apply','POST',body,buyers['WHOLESALE'][0]),'mixed signature intake')
aid=case['afterSaleNo']
review={'orderNo':no,'afterSaleNo':aid,'decision':'REFUND_ONLY','approvedFen':line['unitFen']*12,'reason':'mixed review','returnAddress':''}
detail=ok(call(staff+'detail?afterSaleNo='+aid,token=admin),'mixed signature detail')
for index,parcel in enumerate(pending):
    checks={row['parcelId']:row for row in detail['signatureChecks']}
    assert set(checks)=={known,*pending} and checks[known]['proofType']=='DELIVERY_RECORD', 'known parcel omitted from proof'
    assert checks[known]['status']=='IN_TIME' and checks[known]['returnDays']==7
    assert {p for p,c in checks.items() if c['status']=='PENDING'}==set(pending[index:]), 'proof applied to the wrong parcel'
    assert set(detail['decision']['actions'])=={'CHECK','VERIFY_SIGNATURE'}, 'review offered before final proof'
    assert call(staff+'review','POST',review,admin)['code']==400, 'partial proof allowed approval'
    proof={'orderNo':no,'afterSaleNo':aid,'parcelId':parcel,'decisionVersion':detail['decision']['version'],
           'signedDate':checks[parcel]['submittedDate'],'proofType':'RECIPIENT_CONFIRMATION','reason':'local confirmation'}
    detail=ok(call(staff+'verify-signature','POST',proof,admin),'verify mixed parcel')
assert len(detail['signatureChecks'])==3 and all(c['status']=='IN_TIME' for c in detail['signatureChecks'])
assert detail['decision']['status']=='PENDING_REVIEW' and 'REVIEW_REFUND' in detail['decision']['actions']
assert query("SELECT COUNT(*) FROM cocoflash_shipment_proven WHERE order_no='%s'"%no)=='0', 'prior tracking snapshot masked drift'
# Move the known date from day -2 to day -10, still after pickup on day -15. Review directly.
query("UPDATE cocoflash_mock_parcel SET signed_at=DATE_SUB(signed_at,INTERVAL 8 DAY) WHERE parcel_id='%s'"%known)
try:
    assert call(staff+'review','POST',review,admin)['code']==400, 'changed signed parcel allowed approval'
finally:
    query("UPDATE cocoflash_mock_parcel SET signed_at=DATE_ADD(signed_at,INTERVAL 8 DAY) WHERE parcel_id='%s'"%known)
assert ok(call(staff+'review','POST',review,admin),'restored mixed parcel review')['state']=='READY_REFUND'
assert query("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE order_no='%s'"%no)=='0', 'mixed review issued money'
print('Retail refund HTTP: early partial, ordinary fallback, printed label, pickup, monthly race and unknown funds passed')
print('Procurement HTTP: original terms, tracked intake, proof permissions, replay, expiry and inclusive review passed')
print('Mixed procurement HTTP: signed parcel binding, two pending proofs, source correction and recovery passed')
