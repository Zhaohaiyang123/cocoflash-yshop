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
 return post('submit',{'quoteId':q['quoteId'],'submissionKey':'desk-check-'+uuid.uuid4().hex},member)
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
# The retained synthetic anomaly is supplied explicitly; no source records are rewritten.
bad=os.environ['DESK_HISTORY_BAD_ORDER'];good=os.environ['DESK_HISTORY_GOOD_ORDER']
assert re.fullmatch(r'(?:[0-9a-f]{32}|[1-9][0-9]{0,18})',bad) and re.fullmatch(r'(?:[0-9a-f]{32}|[1-9][0-9]{0,18})',good)
assert sql("SELECT CONCAT(JSON_LENGTH(snapshot_json,'$.lines'),':',(SELECT COUNT(*) FROM cocoflash_purchase_order_line l WHERE l.order_no=o.order_no)) FROM cocoflash_purchase_order o WHERE order_no='"+bad+"'")=='1:0'
def facts():
 return sql("SELECT CONCAT((SELECT state FROM cocoflash_purchase_order WHERE order_no='"+bad+"'),':',(SELECT COUNT(*) FROM cocoflash_purchase_order_line WHERE order_no='"+bad+"'),':',(SELECT COUNT(*) FROM cocoflash_mock_wechat_trade WHERE order_no='"+bad+"'),':',(SELECT COUNT(*) FROM cocoflash_mock_refund WHERE order_no='"+bad+"'),':',(SELECT COUNT(*) FROM cocoflash_mock_sale WHERE order_no='"+bad+"'),':',(SELECT COALESCE(SUM(available_boxes),0) FROM cocoflash_mock_inventory))")
before=facts()
def full_ledger():
 return (sql("SELECT order_no,state,COALESCE(payment_deadline,'') FROM cocoflash_purchase_order WHERE order_no='"+bad+"'"),
         sql("SELECT state,amount_fen,COALESCE(transaction_id,'') FROM cocoflash_mock_wechat_trade WHERE order_no='"+bad+"' ORDER BY order_no"),
         sql("SELECT refund_no,state,amount_fen FROM cocoflash_mock_refund WHERE order_no='"+bad+"' ORDER BY refund_no"),
         sql("SELECT HEX(erp_instance),HEX(erp_sku_id),available_boxes FROM cocoflash_mock_inventory ORDER BY erp_instance,erp_sku_id"),
         sql("SELECT after_sale_no,state,rule_name FROM cocoflash_retail_auto_claim ORDER BY after_sale_no"))
ledger_before=full_ledger()
path='/admin-api/order/cocoflash/desk/'
def read(no,token=ops):return call(path+'search?'+urlencode({'kind':'MALL','value':no}),token=token)
a=ok(read(bad),'missing original');assert len(a)==1 and a[0]['orderNo']==bad
a=a[0];assert a['originalRead']=='INCOMPLETE_LINES' and a['originalReadReason'] and a['lines']==[] and a['shipment'] is None
expected=sql("SELECT JSON_UNQUOTE(JSON_EXTRACT(snapshot_json,'$.totalFen')) FROM cocoflash_purchase_order WHERE order_no='"+bad+"'")
assert expected!='NULL' and a['totalFen']==int(expected)
b=ok(read(good),'healthy original');assert len(b)==1 and b[0]['originalRead']=='COMPLETE' and b[0]['lines']
page=ok(call(path+'orders?page=1&pageSize=20',token=ops),'ordinary list');assert page['total']>=len(page['items']) and any(x['orderNo']==bad and x['originalRead']=='INCOMPLETE_LINES' for x in page['items'])
assert call(path+'orders?page=0&pageSize=20',token=ops)['code']!=0
assert call(path+'search?'+urlencode({'kind':'MALL','value':bad}),token=finance)['code']!=0
assert call(path+'search?'+urlencode({'kind':'MALL','value':bad}),token=product)['code']!=0
assert call(path+'search?'+urlencode({'kind':'MALL','value':bad}),token=ops,tenant='2')['code']!=0
# Mutating the original continues to use the strict order store.
assert call(path+'retry','POST',{'orderNo':bad,'reason':'synthetic verification'},ops).get('code')!=0
assert ok(read(bad),'repeat missing original')[0]['originalRead']=='INCOMPLETE_LINES'
assert facts()==before and full_ledger()==ledger_before
# Build a new synthetic paid original, then remove only its own line as a
# deliberately planted defect. Existing real or historical records are untouched.
quoted=post('quote',{'addressId':address,'lines':[{'skuId':201,'boxes':1}]},member)
assert quoted['snapshot']['canSubmit']
notice=quoted.get('retailNotice') or {}
assert notice.get('policy')!='UNKNOWN', 'synthetic product type must be known'
submission={'quoteId':quoted['quoteId'],'submissionKey':'desk-history-'+uuid.uuid4().hex}
if notice.get('policy')=='REQUIRED':
 assert notice.get('version') and notice.get('text')
 submission.update(retailNoticeAccepted=True,retailNoticeVersion=notice['version'])
o=post('submit',submission,member); paid=pay(o); assert paid['state']=='PAID_WAIT_WAREHOUSE'; corrupted=o['orderNo']
healthy=ok(read(corrupted),'new healthy original')[0]
assert healthy['merchant'] and healthy['supplier'] and healthy['originalRead']=='COMPLETE'
if notice.get('policy')=='REQUIRED':
 assert healthy.get('retailLensConsent') and healthy['retailLensConsent']['version']==notice['version']
else:
 assert healthy.get('retailLensConsent') is None
assert sql("SELECT COUNT(*) FROM cocoflash_purchase_order_line WHERE order_no='"+corrupted+"'")=='1'
query_before=sql("SELECT CONCAT((SELECT COUNT(*) FROM cocoflash_mock_wechat_trade WHERE order_no='"+corrupted+"'),':',(SELECT COUNT(*) FROM cocoflash_mock_refund WHERE order_no='"+corrupted+"'),':',(SELECT COALESCE(SUM(available_boxes),0) FROM cocoflash_mock_inventory))")
sql("DELETE FROM cocoflash_purchase_order_line WHERE order_no='"+corrupted+"'")
damaged=ok(read(corrupted),'paid missing line')[0]
assert damaged['originalRead']=='INCOMPLETE_LINES' and damaged['lines']==[] and damaged['shipment'] is None
assert damaged['totalFen']==healthy['totalFen'] and damaged['merchant']==healthy['merchant'] and damaged['supplier']==healthy['supplier']
assert damaged.get('retailLensConsent')==healthy.get('retailLensConsent')
assert call(path+'retry','POST',{'orderNo':corrupted,'reason':'synthetic verification'},ops).get('code')!=0
assert sql("SELECT CONCAT((SELECT COUNT(*) FROM cocoflash_mock_wechat_trade WHERE order_no='"+corrupted+"'),':',(SELECT COUNT(*) FROM cocoflash_mock_refund WHERE order_no='"+corrupted+"'),':',(SELECT COALESCE(SUM(available_boxes),0) FROM cocoflash_mock_inventory))")==query_before
print('Desk historical read: missing original and healthy neighbor, paging, authorization, known funds and strict recovery passed')
