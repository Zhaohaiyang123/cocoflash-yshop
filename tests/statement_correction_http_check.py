#!/usr/bin/env python3
"""Check accounting against independent mall facts using a disposable synthetic store."""
import json,os,re,subprocess,time,uuid
from pathlib import Path
from urllib.request import Request,urlopen
from urllib.error import HTTPError
from urllib.parse import urlencode,urlparse
base=os.environ['M07_BASE'].rstrip('/');database=os.environ['M07_DATABASE']
if urlparse(base).hostname!='127.0.0.1' or not re.fullmatch(r'cocoflash_upgrade_\d{8}_\d{6}',database):raise SystemExit('Dedicated synthetic store required')
roles=json.loads(Path(os.environ['M07_ROLES_FILE']).read_text());others=json.loads(Path(os.environ['M07_OTHER_ROLES_FILE']).read_text());buyers=json.loads(Path(os.environ['M07_BUYERS_FILE']).read_text())['accounts'];fault=Path(os.environ['M07_PAYMENT_FAULT'])
def call(path,method='GET',body=None,token=None,tenant='1'):
 h={'Content-Type':'application/json','tenant-id':tenant}
 if token:h['Authorization']='Bearer '+token
 try:
  with urlopen(Request(base+path,data=None if body is None else json.dumps(body).encode(),headers=h,method=method),timeout=25) as r:return json.load(r)
 except HTTPError as e:
  try:return json.load(e)
  except Exception:return {'code':e.code}
def ok(v,label):
 if v.get('code')!=0:raise AssertionError(label+' failed: '+str(v.get('code'))+' '+str(v.get('msg',''))[:100])
 return v['data']
def sql(q):
 cmd=[os.environ['M07_MYSQL_BIN'],'--defaults-file='+os.environ['M07_MYSQL_CNF'],'--no-login-paths','--protocol=TCP','--host=127.0.0.1','--port='+os.environ['M07_MYSQL_PORT'],'--batch','--skip-column-names',database]
 r=subprocess.run(cmd,input=q,text=True,capture_output=True)
 if r.returncode:raise AssertionError('Synthetic SQL query failed: '+r.stderr[:150])
 return r.stdout.strip()
def login_staff(role,src):
 a=next(x for x in src if x['purpose']==role);return ok(call('/admin-api/system/auth/login','POST',{'username':a['username'],'password':a['password']}),role)['accessToken']
def login_member():
 a=next(x for x in buyers if x['purpose']=='retail');return ok(call('/app-api/member/auth/login','POST',{'mobile':a['mobile'],'password':a['password']}),'member')['accessToken']
def idval(v):
 assert re.fullmatch(r'(?:[0-9a-f]{32}|[1-9][0-9]{0,18})',v);return v
def marker(v):fault.write_text(v+'\n')
reviewer=login_staff('after_sale_staff',roles);ops=login_staff('order_ops',roles);finance=login_staff('finance_only',roles);product=login_staff('product_only',others);member=login_member();path='/admin-api/order/cocoflash/desk/'
def post(action,body):return ok(call('/app-api/order/cocoflash/'+action,'POST',body,member),action)
address=ok(call('/app-api/address/list?page=1&limit=20',token=member),'address')[0]['id']
def order(boxes=1):
 q=post('quote',{'addressId':address,'lines':[{'skuId':201,'boxes':boxes}]});assert q['snapshot']['canSubmit']
 return post('submit',{'quoteId':q['quoteId'],'submissionKey':'statement-'+uuid.uuid4().hex,'retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'})
def pay(o):
 p=post('payment/prepare',{'orderNo':o['orderNo']});return post('payment/mock-confirm',{'orderNo':o['orderNo'],'requestId':p['requestId']})
def statement():
 day=time.strftime('%Y-%m-%d');return ok(call(path+'finance/statement?'+urlencode({'from':day,'to':day,'pageSize':100}),token=finance),'statement')
def entries(no,kind):return [x for x in statement()['entries'] if x['orderNo']==no and x['kind']==kind]
def reconcile():
 day=time.strftime('%Y-%m-%d');return ok(call(path+'finance/reconcile','POST',{'from':day,'to':day},finance),'reconcile')
def refunds(no):return int(sql("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE order_no='"+idval(no)+"'"))
def new_ordinary(o):
 no=idval(o['orderNo']);line=o['lines'][0]['lineId'];assert re.fullmatch('[0-9a-f]{32}',line)
 a=post('after-sales/apply',{'orderNo':no,'requestKey':'accounting-'+uuid.uuid4().hex,'requestedRemedy':'REFUND_ONLY','reasonCode':'MISSING','details':'synthetic','lines':[{'lineId':line,'boxes':1}]})
 aid=a['afterSaleNo'];assert re.fullmatch('[0-9a-f]{32}',aid)
 amount=o['lines'][0]['unitFen'];staff='/admin-api/order/cocoflash/after-sales/';before=refunds(no)
 review={'orderNo':no,'afterSaleNo':aid,'decision':'REFUND_ONLY','reason':'local review','approvedFen':amount,'returnAddress':''}
 for unprivileged in (ops,finance):assert call(staff+'review','POST',review,unprivileged).get('code')!=0
 assert ok(call(staff+'review','POST',review,reviewer),'staff review')['state']=='READY_REFUND'
 assert post('after-sales/refresh',{'afterSaleNo':aid})['state']=='READY_REFUND' and refunds(no)==before
 version=ok(call(staff+'detail?afterSaleNo='+aid,token=reviewer),'staff detail')['decision']['version']
 request={'orderNo':no,'afterSaleNo':aid,'approvedFen':amount,'decisionVersion':version}
 for unprivileged in (ops,finance):assert call(staff+'refund','POST',request,unprivileged).get('code')!=0
 assert ok(call(staff+'refund','POST',request,reviewer),'staff refund')['state']=='REFUNDED';return a
try:
 marker('OK');sql("UPDATE cocoflash_mock_inventory SET available_boxes=100 WHERE erp_instance='local-synthetic' AND erp_sku_id='TEST-A01'")
 # A real synthetic paid trade at the cutoff is returned by the existing original flow.
 canceled=order();no=idval(canceled['orderNo']);prep=post('payment/prepare',{'orderNo':no});txn=uuid.uuid4().hex
 sql("UPDATE cocoflash_mock_wechat_trade SET state='SUCCESS',transaction_id='"+txn+"',paid_at=(SELECT payment_deadline FROM cocoflash_purchase_order WHERE order_no='"+no+"') WHERE order_no='"+no+"'")
 assert post('payment/refresh',{'orderNo':no})['state']=='REFUNDED';expected=canceled['snapshot']['totalFen'];line=entries(no,'REFUND');assert len(line)==1 and line[0]['comparison']=='MATCH' and line[0]['expectedFen']==expected
 sql("INSERT INTO cocoflash_desk_exception(tenant_id,order_no,kind,issue_key,state,reason,source_ref,first_seen,last_checked) VALUES (1,'"+no+"','PAID_NO_WAREHOUSE','"+txn+"','OPEN','old false alert','"+txn+"',NOW(3),NOW(3))")
 reconcile();items=ok(call(path+'finance/exceptions?page=1&pageSize=100',token=finance),'exceptions');assert any(x['orderNo']==no and x['kind']=='PAID_NO_WAREHOUSE' and x['state']=='RESOLVED' for x in items)
 # A one-fen provider discrepancy must not be marked matching or re-refunded.
 sql("UPDATE cocoflash_mock_refund SET amount_fen=amount_fen-1 WHERE order_no='"+no+"' AND purpose='CANCEL_FULL'")
 line=entries(no,'REFUND');assert len(line)==1 and line[0]['comparison']=='REFUND_MISMATCH' and line[0]['amountFen']==expected-1 and line[0]['expectedFen']==expected
 reconcile();items=ok(call(path+'finance/exceptions?page=1&pageSize=100',token=finance),'exceptions');issue=next(x for x in items if x['orderNo']==no and x['kind']=='REFUND_DIFFERENCE' and x['state']=='OPEN')
 assert refunds(no)==1;assert post('payment/refresh',{'orderNo':no})['state']=='REFUNDED' and refunds(no)==1
 # Narrow finance history cannot expose unrelated operations audit.
 sql("INSERT INTO cocoflash_desk_audit(tenant_id,actor_id,order_no,action,reason,before_state,after_state,created_at) VALUES (1,0,'"+no+"','PRIVATE_OPERATION','not-financial','A','B',NOW(3))")
 audit=ok(call(path+'finance/audit?'+urlencode({'orderNo':no}),token=finance),'finance audit');assert audit['legacyHistory']=='UNKNOWN' and any(x['amountFen']==expected-1 and x['expectedFen']==expected and x['actorName'] for x in audit['records']) and all(x['action']!='PRIVATE_OPERATION' for x in audit['records'])
 assert call(path+'audit?'+urlencode({'orderNo':no}),token=finance).get('code')!=0
 assert call(path+'finance/audit?'+urlencode({'orderNo':no}),token=product).get('code')!=0
 assert call(path+'finance/audit?'+urlencode({'orderNo':no}),token=ops).get('code')!=0
 sql("UPDATE cocoflash_mock_refund SET amount_fen=amount_fen+1 WHERE order_no='"+no+"' AND purpose='CANCEL_FULL'");reconcile()
 items=ok(call(path+'finance/exceptions?page=1&pageSize=100',token=finance),'resolved exceptions');assert any(x['orderNo']==no and x['kind']=='REFUND_DIFFERENCE' and x['state']=='RESOLVED' for x in items)
 audit=ok(call(path+'finance/audit?'+urlencode({'orderNo':no}),token=finance),'resolved audit');assert any(x['afterState']=='RESOLVED' for x in audit['records'])
 # A one-fen provider payment increase is compared with the original mall amount.
 under=order();un=idval(under['orderNo']);pay(under);sql("UPDATE cocoflash_mock_wechat_trade SET amount_fen=amount_fen+1 WHERE order_no='"+un+"'")
 payment=entries(un,'PAYMENT');assert len(payment)==1 and payment[0]['comparison']=='PAYMENT_MISMATCH' and payment[0]['expectedFen']==under['snapshot']['totalFen'] and payment[0]['amountFen']==under['snapshot']['totalFen']+1
 reconcile();items=ok(call(path+'finance/exceptions?page=1&pageSize=100',token=finance),'payment mismatch');assert any(x['orderNo']==un and x['kind']=='PAYMENT_DIFFERENCE' and x['state']=='OPEN' for x in items)
 utxn=sql("SELECT transaction_id FROM cocoflash_mock_wechat_trade WHERE order_no='"+un+"'");assert re.fullmatch('[0-9a-f]{32}',utxn)
 sql("UPDATE cocoflash_mock_handoff SET state='STOPPED' WHERE order_no='"+un+"'; UPDATE cocoflash_purchase_order SET state='PAID_PENDING_HANDOFF' WHERE order_no='"+un+"'")
 reconcile();assert sql("SELECT COUNT(*) FROM cocoflash_desk_exception WHERE order_no='"+un+"' AND kind='PAID_NO_WAREHOUSE'")=='0'
 sql("INSERT INTO cocoflash_desk_exception(tenant_id,order_no,kind,issue_key,state,reason,source_ref,first_seen,last_checked) VALUES (1,'"+un+"','PAID_NO_WAREHOUSE','"+utxn+"','OPEN','previous alert','"+utxn+"',NOW(3),NOW(3))")
 reconcile();assert sql("SELECT state FROM cocoflash_desk_exception WHERE order_no='"+un+"' AND kind='PAID_NO_WAREHOUSE'")=='OPEN'
 # Multiple earlier settled partial claims reduce the residual from mall-approved amounts.
 partial=order(3);pn=idval(partial['orderNo']);assert pay(partial)['state']=='PAID_WAIT_WAREHOUSE'
 # Move this synthetic order's entire payment/acceptance timeline consistently before the 60-second automatic window.
 sql("SET @fixture_now=NOW(3); UPDATE cocoflash_purchase_order SET created_at=DATE_SUB(@fixture_now,INTERVAL 5 MINUTE),payment_deadline=DATE_ADD(@fixture_now,INTERVAL 11 MINUTE) WHERE order_no='"+pn+"'; UPDATE cocoflash_mock_sale SET locked_at=DATE_SUB(@fixture_now,INTERVAL 4 MINUTE) WHERE order_no='"+pn+"'; UPDATE cocoflash_mock_wechat_trade SET created_at=DATE_SUB(@fixture_now,INTERVAL 210 SECOND),paid_at=DATE_SUB(@fixture_now,INTERVAL 3 MINUTE) WHERE order_no='"+pn+"'; UPDATE cocoflash_payment_receipt SET paid_at=DATE_SUB(@fixture_now,INTERVAL 3 MINUTE),observed_at=DATE_SUB(@fixture_now,INTERVAL 150 SECOND) WHERE order_no='"+pn+"'; UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(@fixture_now,INTERVAL 2 MINUTE) WHERE order_no='"+pn+"'")
 assert sql("SELECT COUNT(*) FROM cocoflash_purchase_order o JOIN cocoflash_mock_sale s ON s.order_no=o.order_no JOIN cocoflash_mock_wechat_trade t ON t.order_no=o.order_no JOIN cocoflash_payment_receipt r ON r.order_no=o.order_no JOIN cocoflash_mock_handoff h ON h.order_no=o.order_no WHERE o.order_no='"+pn+"' AND o.created_at<s.locked_at AND s.locked_at<t.created_at AND t.created_at<t.paid_at AND t.paid_at=r.paid_at AND r.paid_at<r.observed_at AND r.observed_at<h.accepted_at AND h.accepted_at<NOW(3)")=='1', 'statement fixture chronology invalid'
 new_ordinary(partial);new_ordinary(partial)
 sql("UPDATE cocoflash_mock_handoff SET state='STOPPED' WHERE order_no='"+pn+"'; UPDATE cocoflash_purchase_order SET state='REFUND_PENDING' WHERE order_no='"+pn+"'")
 assert post('payment/refresh',{'orderNo':pn})['state']=='REFUNDED'
 residual=partial['snapshot']['totalFen']-2*partial['lines'][0]['unitFen'];rows=entries(pn,'REFUND');assert len(rows)==3 and all(x['comparison']=='MATCH' for x in rows)
 assert any(x['amountFen']==residual and x['expectedFen']==residual for x in rows)
 # Inconsistent provider refund on one partial prevents an ungrounded residual match.
 case_ref=sql("SELECT refund_no FROM cocoflash_after_sale WHERE order_no='"+pn+"' AND state='REFUNDED' ORDER BY created_at LIMIT 1");assert re.fullmatch('[0-9a-f]{32}',case_ref)
 sql("UPDATE cocoflash_after_sale SET updated_at=DATE_ADD(NOW(3),INTERVAL 1 DAY) WHERE refund_no='"+case_ref+"'")
 assert any(x['comparison']=='REFUND_REVIEW' for x in entries(pn,'REFUND'))
 sql("UPDATE cocoflash_after_sale SET updated_at=DATE_SUB(NOW(3),INTERVAL 1 MINUTE) WHERE refund_no='"+case_ref+"'")
 # Source completion later than cancellation is contradictory even if the mall closure is earlier.
 sql("UPDATE cocoflash_mock_refund r JOIN cocoflash_mock_refund c ON c.order_no=r.order_no AND c.purpose='CANCEL_FULL' SET r.completed_at=DATE_ADD(c.completed_at,INTERVAL 1 SECOND) WHERE r.refund_no='"+case_ref+"'")
 assert any(x['comparison']=='REFUND_REVIEW' for x in entries(pn,'REFUND'))
 sql("UPDATE cocoflash_mock_refund r JOIN cocoflash_mock_refund c ON c.order_no=r.order_no AND c.purpose='CANCEL_FULL' SET r.completed_at=c.completed_at WHERE r.refund_no='"+case_ref+"'")
 assert any(x['comparison']=='REFUND_REVIEW' for x in entries(pn,'REFUND'))
 sql("UPDATE cocoflash_mock_refund r JOIN cocoflash_mock_refund c ON c.order_no=r.order_no AND c.purpose='CANCEL_FULL' SET r.completed_at=DATE_SUB(c.completed_at,INTERVAL 1 SECOND) WHERE r.refund_no='"+case_ref+"'")
 # Equal millisecond timestamps do not prove which settlement occurred first.
 sql("UPDATE cocoflash_after_sale a JOIN cocoflash_mock_refund c ON c.order_no=a.order_no AND c.purpose='CANCEL_FULL' SET a.updated_at=c.completed_at WHERE a.refund_no='"+case_ref+"'")
 assert any(x['comparison']=='REFUND_REVIEW' for x in entries(pn,'REFUND'))
 sql("UPDATE cocoflash_after_sale SET updated_at=DATE_SUB(NOW(3),INTERVAL 1 MINUTE) WHERE refund_no='"+case_ref+"'")
 sql("UPDATE cocoflash_mock_refund SET amount_fen=amount_fen-1 WHERE refund_no='"+case_ref+"'")
 rows=entries(pn,'REFUND');assert any(x['comparison']=='REFUND_MISMATCH' for x in rows) and any(x['comparison']=='REFUND_REVIEW' for x in rows)
 # Genuine paid-but-not-handed-off remains an open operational exception; held/cancelled do not.
 held=order();hn=idval(held['orderNo']);pay(held);sql("UPDATE cocoflash_mock_handoff SET state='STOPPED' WHERE order_no='"+hn+"'; UPDATE cocoflash_purchase_order SET state='QUALIFICATION_HOLD' WHERE order_no='"+hn+"'");reconcile()
 items=ok(call(path+'finance/exceptions?page=1&pageSize=100',token=finance),'held exceptions');assert not any(x['orderNo']==hn and x['kind']=='PAID_NO_WAREHOUSE' and x['state']=='OPEN' for x in items)
 sql("UPDATE cocoflash_purchase_order SET state='PAID_PENDING_HANDOFF' WHERE order_no='"+hn+"'");reconcile()
 items=ok(call(path+'finance/exceptions?page=1&pageSize=100',token=finance),'stuck exceptions');assert any(x['orderNo']==hn and x['kind']=='PAID_NO_WAREHOUSE' and x['state']=='OPEN' for x in items)
 sql("UPDATE cocoflash_purchase_order SET state='QUALIFICATION_HOLD' WHERE order_no='"+hn+"'");reconcile()
 items=ok(call(path+'finance/exceptions?page=1&pageSize=100',token=finance),'rechecked exceptions');assert any(x['orderNo']==hn and x['kind']=='PAID_NO_WAREHOUSE' and x['state']=='RESOLVED' for x in items)
 # Ambiguous historic originals keep their existing alert unresolved.
 historic=order();inumber=idval(historic['orderNo']);pay(historic);duplicate=uuid.uuid4().hex
 itxn=sql("SELECT transaction_id FROM cocoflash_mock_wechat_trade WHERE order_no='"+inumber+"'");assert re.fullmatch('[0-9a-f]{32}',itxn)
 sql("UPDATE cocoflash_purchase_order SET state='QUALIFICATION_HOLD' WHERE order_no='"+inumber+"'; INSERT INTO cocoflash_purchase_order(order_no,tenant_id,member_id,quote_id,snapshot_json,state,reason,shortages_json,created_at,updated_at) SELECT '"+duplicate+"',tenant_id,member_id,quote_id,snapshot_json,'WAIT_PAY','',shortages_json,NOW(3),NOW(3) FROM cocoflash_purchase_order WHERE order_no='"+inumber+"'; INSERT INTO cocoflash_desk_exception(tenant_id,order_no,kind,issue_key,state,reason,source_ref,first_seen,last_checked) VALUES (1,'"+inumber+"','PAID_NO_WAREHOUSE','"+itxn+"','OPEN','historic alert','"+itxn+"',NOW(3),NOW(3))")
 reconcile();assert sql("SELECT state FROM cocoflash_desk_exception WHERE order_no='"+inumber+"' AND kind='PAID_NO_WAREHOUSE'")=='OPEN'
 # Missing provider input never closes existing discrepancies or claims zero total.
 marker('PAYMENT_READ_UNAVAILABLE');missing=statement();assert not missing['sourceComplete'] and missing['total'] is None
 assert not reconcile()['sourceComplete']
 items=ok(call(path+'finance/exceptions?page=1&pageSize=100',token=finance),'unknown source exceptions');assert any(x['orderNo']==un and x['kind']=='PAYMENT_DIFFERENCE' and x['state']=='OPEN' for x in items)
 marker('OK')
 print('Statement correction: 1-fen discrepancies, residual after partials, narrow audit, held versus stuck and unknown source passed')
finally:marker('OK')
