#!/usr/bin/env python3
"""Verify the transaction desk only against a dedicated loopback mock store."""
import json, os, re, subprocess, time, uuid
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.request import Request,urlopen
from urllib.error import HTTPError
from urllib.parse import urlencode,urlparse

base=os.environ['M07_BASE'].rstrip('/');database=os.environ['M07_DATABASE']
if urlparse(base).hostname!='127.0.0.1' or not re.fullmatch(r'cocoflash_upgrade_\d{8}_\d{6}',database):raise SystemExit('Dedicated synthetic store required')
roles=json.loads(Path(os.environ['M07_ROLES_FILE']).read_text());others=json.loads(Path(os.environ['M07_OTHER_ROLES_FILE']).read_text())
buyers=json.loads(Path(os.environ['M07_BUYERS_FILE']).read_text())['accounts']; fault=Path(os.environ['M07_PAYMENT_FAULT'])

def call(path,method='GET',body=None,token=None,tenant='1'):
 h={'Content-Type':'application/json','tenant-id':tenant}
 if token:h['Authorization']='Bearer '+token
 try:
  with urlopen(Request(base+path,data=None if body is None else json.dumps(body).encode(),headers=h,method=method),timeout=25) as r:return json.load(r)
 except HTTPError as e:
  try:return json.load(e)
  except Exception:return {'code':e.code}
def ok(r,label):
 if r.get('code')!=0:raise AssertionError(label+' failed, code='+str(r.get('code'))+' reason='+str(r.get('msg',''))[:100])
 return r['data']
def sql(q):
 cmd=[os.environ['M07_MYSQL_BIN'],'--defaults-file='+os.environ['M07_MYSQL_CNF'],'--no-login-paths','--protocol=TCP','--host=127.0.0.1','--port='+os.environ['M07_MYSQL_PORT'],'--batch','--skip-column-names',database]
 r=subprocess.run(cmd,input=q,text=True,capture_output=True)
 if r.returncode:raise AssertionError('Synthetic SQL query failed: '+r.stderr[:150])
 return r.stdout.strip()
def login_staff(purpose,source):
 a=next(x for x in source if x['purpose']==purpose)
 return ok(call('/admin-api/system/auth/login','POST',{'username':a['username'],'password':a['password']}),purpose)['accessToken']
def login_member(purpose):
 a=next(x for x in buyers if x['purpose']==purpose)
 return ok(call('/app-api/member/auth/login','POST',{'mobile':a['mobile'],'password':a['password']}),purpose)['accessToken']
def post(path,data,token):return ok(call('/app-api/order/cocoflash/'+path,'POST',data,token),path)
def until(fn,seconds=90):
 end=time.monotonic()+seconds
 while time.monotonic()<end:
  value=fn()
  if value:return value
  time.sleep(.5)
 raise AssertionError('Expected automatic recovery was not observed in '+str(seconds)+' seconds')
ops=login_staff('order_ops',roles);finance=login_staff('finance_only',roles);product=login_staff('product_only',others);member=login_member('retail')
address=ok(call('/app-api/address/list?page=1&limit=20',token=member),'address')[0]['id']
def new_order():
 q=post('quote',{'addressId':address,'lines':[{'skuId':201,'boxes':1}]},member);assert q['snapshot']['canSubmit']
 return post('submit',{'quoteId':q['quoteId'],'submissionKey':'desk-check-'+uuid.uuid4().hex,'retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},member)
def pay(order):
 p=post('payment/prepare',{'orderNo':order['orderNo']},member)
 return post('payment/mock-confirm',{'orderNo':order['orderNo'],'requestId':p['requestId']},member)
def ident(no):
 assert re.fullmatch(r'(?:[0-9a-f]{32}|[1-9][0-9]{0,18})',no);return no
def marker(value):fault.write_text(value+'\n')
path='/admin-api/order/cocoflash/desk/'
def search(kind,value,token=ops):return ok(call(path+'search?'+urlencode({'kind':kind,'value':value}),token=token),'search')
def poll_state(no,state):
 return until(lambda:sql("SELECT state FROM cocoflash_purchase_order WHERE order_no='"+ident(no)+"'")==state)
try:
 marker('OK')
 sql("UPDATE cocoflash_mock_inventory SET available_boxes=100 WHERE erp_instance='local-synthetic' AND erp_sku_id='TEST-A01'")
 o=new_order(); paid=pay(o);no=ident(o['orderNo']);assert paid['state']=='PAID_WAIT_WAREHOUSE'
 r=search('MALL',no);assert len(r)==1 and r[0]['orderNo']==no and r[0]['supplierRead']=='READ'
 supplier=r[0]['supplier']['supplierSaleId'];txn=r[0]['merchant']['transactionId'];handoff=r[0]['warehouseJob']
 assert r[0]['supplierIdStatus']=='KNOWN' and supplier and supplier!=no and handoff and supplier!=handoff and txn
 parcel='desk-'+no;tracking='DESK'+no
 sql("INSERT INTO cocoflash_mock_shipment_job(order_no,handoff_no,read_complete) VALUES ('"+no+"','"+handoff+"',1)")
 sql("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at,signed_at) VALUES ('"+parcel+"','"+no+"','"+handoff+"','TEST','"+tracking+"',DATE_SUB(NOW(),INTERVAL 2 DAY),DATE_SUB(NOW(),INTERVAL 1 DAY),NOW())")
 line=o['lines'][0]['lineId'];assert re.fullmatch('[0-9a-f]{32}',line)
 sql("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) VALUES ('"+parcel+"','"+line+"','local-synthetic','TEST-A01',1,'DESKLOT')")
 for kind,value in [('SUPPLIER',supplier),('TRANSACTION',txn),('TRACKING',tracking)]:assert [x['orderNo'] for x in search(kind,value)]==[no]
 historical=sql("SELECT o.order_no FROM cocoflash_purchase_order o JOIN cocoflash_mock_sale s ON s.order_no=o.order_no LEFT JOIN cocoflash_mock_sale_identity i ON i.order_no=o.order_no WHERE o.tenant_id=1 AND i.order_no IS NULL ORDER BY o.created_at LIMIT 1")
 if historical:
  old=search('MALL',ident(historical));assert len(old)==1 and old[0]['supplierIdStatus']=='UNAVAILABLE' and old[0]['supplier']['supplierSaleId'] is None
 planned='PLAN'+no;sql("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,printed_at) VALUES ('plan-"+no+"','"+no+"','"+handoff+"','TEST','"+planned+"',NOW())")
 assert search('TRACKING',planned)==[]
 assert call(path+'search?'+urlencode({'kind':'MALL','value':no}),token=finance).get('code')!=0
 assert call(path+'search?'+urlencode({'kind':'MALL','value':no}),token=product).get('code')!=0
 assert call(path+'search?'+urlencode({'kind':'MALL','value':no}),token=ops,tenant='2').get('code')!=0
 assert call(path+'finance/statement?from=2026-01-01&to=2026-01-02',token=ops).get('code')!=0
 assert call(path+'finance/statement?from=2026-01-01&to=2026-01-02',token=product).get('code')!=0
 today=time.strftime('%Y-%m-%d'); statement=ok(call(path+'finance/statement?'+urlencode({'from':today,'to':today}),token=finance),'statement')
 assert statement['sourceComplete'] and any(x['orderNo']==no and x['comparison']=='MATCH' for x in statement['entries'])
 marker('PAYMENT_READ_UNAVAILABLE'); unknown=search('MALL',no)[0];assert unknown['merchantRead']=='UNKNOWN' and unknown['merchant'] is None
 unavailable=ok(call(path+'finance/statement?'+urlencode({'from':today,'to':today}),token=finance),'unknown statement');assert not unavailable['sourceComplete'] and unavailable['total'] is None
 assert call(path+'search?'+urlencode({'kind':'TRANSACTION','value':txn}),token=ops).get('code')!=0
 marker('OK')
 # Controlled synthetic mismatches do not modify real funds or vendor stock.
 mismatch=new_order();pay(mismatch);mn=ident(mismatch['orderNo'])
 sql("UPDATE cocoflash_payment_receipt SET amount_fen=amount_fen+1 WHERE order_no='"+mn+"'")
 refundno=uuid.uuid4().hex
 sql("INSERT INTO cocoflash_mock_refund(refund_no,order_no,purpose,transaction_id,amount_fen,state,completed_at) SELECT '"+refundno+"',order_no,'TEST_MISSING',transaction_id,1,'SUCCESS',NOW(3) FROM cocoflash_mock_wechat_trade WHERE order_no='"+mn+"'")
 missing=new_order();pay(missing);hn=ident(missing['orderNo']);sql("UPDATE cocoflash_mock_handoff SET state='UNKNOWN' WHERE order_no='"+hn+"'")
 out=ok(call(path+'finance/reconcile','POST',{'from':today,'to':today},finance),'reconcile');assert out['sourceComplete']
 rows=ok(call(path+'finance/exceptions?page=1&pageSize=100',token=finance),'exceptions')
 assert any(x['orderNo']==mn and x['kind']=='PAYMENT_DIFFERENCE' and x['state']=='OPEN' for x in rows)
 assert any(x['orderNo']==mn and x['kind']=='REFUND_DIFFERENCE' and x['state']=='OPEN' for x in rows)
 held=next(x for x in rows if x['orderNo']==hn and x['kind']=='PAID_NO_WAREHOUSE' and x['state']=='OPEN');assert held['nextAction'] and held['sourceRef']
 op_rows=ok(call(path+'operations/exceptions?page=1&pageSize=100',token=ops),'operations exceptions');assert any(x['orderNo']==hn for x in op_rows)
 assert call(path+'operations/exceptions?page=1&pageSize=100',token=finance).get('code')!=0
 ok(call(path+'exceptions/assign','POST',{'orderNo':hn,'kind':held['kind'],'issueKey':held['issueKey'],'reason':'核对原单'},ops),'assign')
 assert any(x['action']=='ASSIGN' and x['actorId'] for x in ok(call(path+'audit?'+urlencode({'orderNo':hn}),token=ops),'audit'))
 # A fresh original reaches its deadline with no customer or staff reads.
 timer=new_order(); timed=ident(timer['orderNo'])
 post('payment/prepare',{'orderNo':timed},member)
 normal=sql("SELECT TIMESTAMPDIFF(SECOND,s.locked_at,o.payment_deadline) FROM cocoflash_purchase_order o JOIN cocoflash_mock_sale s ON s.order_no=o.order_no WHERE o.order_no='"+timed+"'")
 assert normal=='900', 'normal original deadline must remain 900 seconds, got '+normal
 stock=sql("SELECT available_boxes FROM cocoflash_mock_inventory WHERE erp_instance='local-synthetic' AND erp_sku_id='TEST-A01'")
 sql("UPDATE cocoflash_purchase_order o JOIN cocoflash_mock_sale s ON s.order_no=o.order_no SET s.locked_at=DATE_SUB(NOW(3),INTERVAL 897 SECOND),o.payment_deadline=DATE_ADD(NOW(3),INTERVAL 3 SECOND) WHERE o.order_no='"+timed+"'")
 before=sql("SELECT o.state,s.state,t.state,TIMESTAMPDIFF(MICROSECOND,NOW(3),o.payment_deadline) FROM cocoflash_purchase_order o JOIN cocoflash_mock_sale s ON s.order_no=o.order_no JOIN cocoflash_mock_wechat_trade t ON t.order_no=o.order_no WHERE o.order_no='"+timed+"'").split("\t")
 assert before[:3]==['WAIT_PAY','LOCKED','UNPAID'] and 0<int(before[3])<=3000000, 'original not waiting before deadline: '+str(before)
 window=sql("SELECT TIMESTAMPDIFF(MICROSECOND,s.locked_at,o.payment_deadline) FROM cocoflash_purchase_order o JOIN cocoflash_mock_sale s ON s.order_no=o.order_no WHERE o.order_no='"+timed+"'")
 assert window=='900000000', 'shifted lock window is not exactly 900 seconds: '+window
 poll_state(timed,'CANCELLED')
 elapsed=int(sql("SELECT TIMESTAMPDIFF(MICROSECOND,payment_deadline,updated_at) FROM cocoflash_purchase_order WHERE order_no='"+timed+"'"))
 assert elapsed>=0, 'cancelled before deadline'
 assert sql("SELECT state FROM cocoflash_mock_wechat_trade WHERE order_no='"+timed+"'")=='CLOSED', 'unattended payment was not closed'
 assert sql("SELECT (SELECT COUNT(*) FROM cocoflash_payment_receipt WHERE order_no='"+timed+"'),(SELECT COUNT(*) FROM cocoflash_mock_handoff WHERE order_no='"+timed+"')")=='0\t0', 'unpaid original has a receipt or handoff'
 assert sql("SELECT state FROM cocoflash_mock_sale WHERE order_no='"+timed+"'")=='RELEASED', 'unattended sale was not released'
 assert sql("SELECT released_boxes FROM cocoflash_mock_sale_line WHERE order_no='"+timed+"'")=='1', 'original box was not released exactly once'
 assert int(sql("SELECT available_boxes FROM cocoflash_mock_inventory WHERE erp_instance='local-synthetic' AND erp_sku_id='TEST-A01'"))==int(stock)+1, 'physical mock inventory did not recover exactly one box'
 print('Timer receipt: lock window 900.000s; before remaining %.3fs; after deadline %.3fs; CANCELLED CLOSED RELEASED; one box' % (int(before[3])/1000000,elapsed/1000000),flush=True)
 # Timeout happens without any customer request after the fixture clock shift.
 timeout=new_order();tn=ident(timeout['orderNo'])
 paid_order=new_order();guard=ident(paid_order['orderNo'])
 prepared=post('payment/prepare',{'orderNo':guard},member)
 marker('PAYMENT_READ_UNAVAILABLE')
 assert post('payment/mock-confirm',{'orderNo':guard,'requestId':prepared['requestId']},member)['state']=='PAYMENT_CHECK_PENDING'
 sql("UPDATE cocoflash_purchase_order o JOIN cocoflash_mock_sale s ON s.order_no=o.order_no SET s.locked_at=DATE_SUB(NOW(3),INTERVAL 897 SECOND),o.payment_deadline=DATE_ADD(NOW(3),INTERVAL 3 SECOND) WHERE o.order_no='"+guard+"'")
 assert sql("SELECT t.paid_at<o.payment_deadline FROM cocoflash_mock_wechat_trade t JOIN cocoflash_purchase_order o ON o.order_no=t.order_no WHERE t.order_no='"+guard+"'")=='1', 'payment was not timely'
 sql("UPDATE cocoflash_mock_sale SET locked_at=DATE_SUB(NOW(3),INTERVAL 16 MINUTE) WHERE order_no='"+tn+"'; UPDATE cocoflash_purchase_order SET payment_deadline=DATE_SUB(NOW(3),INTERVAL 1 MINUTE) WHERE order_no='"+tn+"'")
 poll_state(tn,'PAYMENT_CHECK_PENDING'); assert sql("SELECT state FROM cocoflash_mock_sale WHERE order_no='"+tn+"'")=='LOCKED'
 until(lambda: sql("SELECT NOW(3)>=payment_deadline FROM cocoflash_purchase_order WHERE order_no='"+guard+"'")=='1')
 assert sql("SELECT state FROM cocoflash_mock_sale WHERE order_no='"+guard+"'")=='LOCKED', 'paid original lost reservation while payment read unavailable'
 assert sql("SELECT released_boxes FROM cocoflash_mock_sale_line WHERE order_no='"+guard+"'")=='0', 'paid original released while payment read unavailable'
 marker('OK');poll_state(tn,'CANCELLED');assert sql("SELECT state FROM cocoflash_mock_sale WHERE order_no='"+tn+"'")=='RELEASED'
 poll_state(guard,'PAID_WAIT_WAREHOUSE')
 assert sql("SELECT (SELECT COUNT(*) FROM cocoflash_mock_handoff WHERE order_no='"+guard+"'),(SELECT COUNT(*) FROM cocoflash_mock_refund WHERE order_no='"+guard+"'),(SELECT released_boxes FROM cocoflash_mock_sale_line WHERE order_no='"+guard+"')")=='1\t0\t0', 'paid original handoff/refund/release mismatch'
 assert sql("SELECT released_boxes FROM cocoflash_mock_sale_line WHERE order_no='"+timed+"'")=='1', 'scheduler released original twice'
 # A received payment keeps the original sale and retries the same handoff without customer visits.
 order=new_order();pn=ident(order['orderNo']);marker('HANDOFF_UNAVAILABLE');pending=pay(order);assert pending['state']=='PAID_PENDING_HANDOFF'
 assert call(path+'retry','POST',{'orderNo':pn,'reason':'岗位复核'},product).get('code')!=0
 with ThreadPoolExecutor(max_workers=2) as pool:
  attempts=list(pool.map(lambda _:call(path+'retry','POST',{'orderNo':pn,'reason':'岗位复核'},ops),range(2)))
 assert any(x.get('code')==0 for x in attempts), 'authorized staff could not retry'
 assert sql("SELECT COUNT(*) FROM cocoflash_desk_audit WHERE order_no='"+pn+"' AND action='RECOVER' AND actor_id<>0")!='0'
 marker('OK');poll_state(pn,'PAID_WAIT_WAREHOUSE')
 assert sql("SELECT (SELECT COUNT(*) FROM cocoflash_mock_sale WHERE order_no='"+pn+"'),(SELECT COUNT(*) FROM cocoflash_mock_handoff WHERE order_no='"+pn+"')")=='1\t1'
 print('Ledger desk: four IDs, scoped staff, unknown sources, three differences, unattended expiry, concurrent retry and original handoff passed')
finally:marker('OK')
