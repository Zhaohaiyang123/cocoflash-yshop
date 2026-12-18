#!/usr/bin/env python3
"""Read warehouse trace only in the explicitly configured isolated synthetic store."""
import json, os, re, subprocess, uuid
from urllib.parse import quote, urlparse
from urllib.request import Request, urlopen
from urllib.error import HTTPError

e=os.environ; base=e['BUYER_API_URL'].rstrip('/'); db=e['BUYER_API_DATABASE']
assert urlparse(base).hostname=='127.0.0.1' and re.fullmatch(r'buyer_pay_[a-z0-9_]+',db)
def call(path, method='GET', body=None, token=None, tenant='1'):
    headers={'tenant-id':tenant,'Content-Type':'application/json'}
    if token: headers['Authorization']='Bearer '+token
    try:
        with urlopen(Request(base+path,headers=headers,method=method,data=None if body is None else json.dumps(body).encode()),timeout=30) as r: return json.load(r)
    except HTTPError as r:
        try: return json.load(r)
        except ValueError: return {'code':r.code}
def ok(value, stage):
    if value.get('code')!=0: raise AssertionError(stage+' code '+str(value.get('code')))
    return value['data']
def sql(query):
    cmd=[e['ORDER_MYSQL_BIN'],'--defaults-file='+e['ORDER_MYSQL_DEFAULTS'],'--no-login-paths','--protocol=TCP','--host=127.0.0.1','--port='+e['ORDER_MYSQL_PORT'],'--batch','--skip-column-names',db]
    r=subprocess.run(cmd,input=query,text=True,capture_output=True)
    if r.returncode: raise AssertionError('isolated warehouse fixture SQL failed')
    return r.stdout.strip()
pw=e['BUYER_API_PASSWORD']
def login(path, body): return ok(call(path,'POST',body),'login')['accessToken']
admin=login('/admin-api/system/auth/login',{'username':'admin','password':pw})
rule=ok(call('/admin-api/order/cocoflash/rule',token=admin),'checkout rule')
if rule is None: ok(call('/admin-api/order/cocoflash/rule','PUT',{'version':0,'wholesaleMinimum':10,'freightFen':800},admin),'fixture rule')
reader=login('/admin-api/system/auth/login',{'username':e['CATALOG_READ_USER'],'password':pw})
members=[login('/app-api/member/auth/login',{'mobile':e['ORDER_MOBILE_1'],'password':pw}), login('/app-api/member/auth/login',{'mobile':e['ORDER_MOBILE_2'],'password':pw})]
products=ok(call('/admin-api/product/cocoflash/page?pageNo=1&pageSize=100',token=admin),'products')['list']
product=next(p for p in products if p['sourceCode']=='TEST-A'); sku=next(s['id'] for s in product['skus'] if s['erpSkuCode']=='TEST-A01')
sql("UPDATE cocoflash_mock_inventory SET available_boxes=100 WHERE erp_instance='local-synthetic' AND erp_sku_id='TEST-A01'")
seed=uuid.uuid4().hex[:10]; common='Trace+'+seed; other_lot='Other-'+seed; orders=[]
for idx,member in enumerate(members):
    address=ok(call('/app-api/address/addAndEdit','POST',{'realName':'Sample Recipient','address':'Synthetic District','detail':'Test Street '+str(idx),'phone':'13900006127','isDefault':1,'postCode':''},member),'address')
    q=ok(call('/app-api/order/cocoflash/quote','POST',{'addressId':address,'lines':[{'skuId':sku,'boxes':3 if idx==0 else 1}]},member),'quote')
    assert q['snapshot']['canSubmit'], 'quote blocked: '+str(q['snapshot']['reason'])
    order=ok(call('/app-api/order/cocoflash/submit','POST',{'quoteId':q['quoteId'],'submissionKey':'trace-'+seed+'-'+str(idx),'retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},member),'submit'); no=order['orderNo']
    assert re.fullmatch(r'(?:[0-9a-f]{32}|[1-9][0-9]{0,19})',no)
    payment=ok(call('/app-api/order/cocoflash/payment/prepare','POST',{'orderNo':no},member),'prepare')
    paid=ok(call('/app-api/order/cocoflash/payment/mock-confirm','POST',{'orderNo':no,'requestId':payment['requestId']},member),'payment')
    assert paid['state']=='PAID_WAIT_WAREHOUSE'
    handoff=paid['handoffNo']; assert re.fullmatch(r'[0-9a-f]{32}',handoff)
    orders.append((no,handoff,order['lines'][0]['lineId']))
    sql("INSERT INTO cocoflash_mock_shipment_job VALUES ('%s','%s',1)"%(no,handoff))
    for suffix,qty,lot in ([('a',1,common),('b',2,other_lot)] if idx==0 else [('a',1,common)]):
        parcel='w'+seed+str(idx)+suffix
        sql("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at,signed_at) VALUES ('%s','%s','%s','local','%s','2026-12-01 10:00','2026-12-01 11:00','2026-12-02 12:00')"%(parcel,no,handoff,parcel))
        sql("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) SELECT '%s',order_line_id,erp_instance,erp_sku_id,%d,'%s' FROM cocoflash_mock_sale_line WHERE order_no='%s'"%(parcel,qty,lot,no))
# A preprinted packing plan contains rows but no actual dispatch or carrier event.
no,handoff,line=orders[0]; placeholder='w'+seed+'plan'
sql("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,tracking_no,printed_at) VALUES ('%s','%s','%s','planned','2026-12-01 09:00')"%(placeholder,no,handoff))
sql("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) SELECT '%s',order_line_id,erp_instance,erp_sku_id,3,'%s' FROM cocoflash_mock_sale_line WHERE order_no='%s'"%(placeholder,common,no))
# A different tenant has an independent candidate with the same lot. It must
# neither appear nor cause the authorized tenant's query to fail.
foreign='f'+seed+'0'*21
sql("INSERT INTO cocoflash_purchase_order(order_no,tenant_id,member_id,quote_id,snapshot_json,state,reason,shortages_json,created_at,updated_at) SELECT '%s',122,member_id,quote_id,snapshot_json,state,reason,shortages_json,created_at,updated_at FROM cocoflash_purchase_order WHERE order_no='%s'"%(foreign,no))
fparcel='w'+seed+'foreign'
sql("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at) VALUES ('%s','%s','%s','local','foreign','2026-12-01 10:00')"%(fparcel,foreign,handoff))
sql("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) SELECT '%s',order_line_id,erp_instance,erp_sku_id,1,'%s' FROM cocoflash_mock_sale_line WHERE order_no='%s'"%(fparcel,common,no))
trace='/admin-api/order/cocoflash/shipment/trace?lot='+quote(common,safe='')
assert call(trace,token=reader)['code']!=0 and call(trace,token=members[0])['code']!=0
assert call(trace,token=admin,tenant='122')['code']!=0
# Before any customer GET, an incomplete source is visible as unresolved, then recovers.
second=orders[1][0]
sql("UPDATE cocoflash_mock_shipment_job SET read_complete=0 WHERE order_no='%s'"%second)
unknown=ok(call(trace,token=admin),'unknown before first read')
u=next(x for x in unknown['orders'] if x['orderNo']==second)
assert not u['packages'] and u['incompleteReason']
sql("UPDATE cocoflash_mock_shipment_job SET read_complete=1 WHERE order_no='%s'"%second)
# No customer shipment GET has occurred; the search reconstructs both original orders.
assert not ok(call('/admin-api/order/cocoflash/shipment/trace?lot='+quote(common.lower(),safe=''),token=admin),'case-sensitive lot')['orders']
a=ok(call(trace,token=admin),'trace before customer read'); assert {x['orderNo'] for x in a['orders']}=={x[0] for x in orders}
assert all(x['memberId'] and len(x['packages'])==1 and all(l['lot']==common for p in x['packages'] for l in p['lines']) for x in a['orders'])
print('Raw synthetic matching line:', {'boxes': a['orders'][0]['packages'][0]['lines'][0]['boxes'], 'lot': a['orders'][0]['packages'][0]['lines'][0]['lot']})
assert all(x['incompleteReason'] is None for x in a['orders'])
p1=ok(call(trace+'&pageSize=1',token=admin),'first page'); assert len(p1['orders'])==1 and p1['nextCursor']
p2=ok(call(trace+'&pageSize=1&cursor='+quote(p1['nextCursor']),token=admin),'second page'); assert len(p2['orders'])==1 and p2['nextCursor'] is None
assert p1['orders'][0]['orderNo']!=p2['orders'][0]['orderNo']
specific=ok(call(trace+'&orderNo='+no,token=admin),'specific'); assert len(specific['packages'])==1 and specific['packages'][0]['lines'][0]['lot']==common
before=sql("SELECT o.state,s.amount_fen,(SELECT COUNT(*) FROM cocoflash_payment_receipt WHERE order_no=o.order_no),(SELECT SUM(locked_boxes-released_boxes) FROM cocoflash_mock_sale_line WHERE order_no=o.order_no) FROM cocoflash_purchase_order o JOIN cocoflash_mock_sale s ON s.order_no=o.order_no WHERE o.order_no='%s'"%no)
# An unreadable source preserves the matching known lot and marks it incomplete.
sql("UPDATE cocoflash_mock_shipment_job SET read_complete=0 WHERE order_no='%s'"%no)
b=ok(call(trace,token=admin),'incomplete'); item=next(x for x in b['orders'] if x['orderNo']==no); assert item['packages'] and item['incompleteReason']
sql("UPDATE cocoflash_mock_shipment_job SET read_complete=1 WHERE order_no='%s'"%no)
assert next(x for x in ok(call(trace,token=admin),'recovered')['orders'] if x['orderNo']==no)['incompleteReason'] is None
# An impossible carrier event is not a packing plan.
sql("UPDATE cocoflash_mock_parcel SET picked_up_at='2026-12-01 11:00' WHERE parcel_id='%s'"%placeholder)
assert next(x for x in ok(call(trace,token=admin),'contradiction')['orders'] if x['orderNo']==no)['incompleteReason']
sql("UPDATE cocoflash_mock_parcel SET picked_up_at=NULL WHERE parcel_id='%s'"%placeholder)
assert next(x for x in ok(call(trace,token=admin),'recovered contradiction')['orders'] if x['orderNo']==no)['incompleteReason'] is None
assert sql("SELECT o.state,s.amount_fen,(SELECT COUNT(*) FROM cocoflash_payment_receipt WHERE order_no=o.order_no),(SELECT SUM(locked_boxes-released_boxes) FROM cocoflash_mock_sale_line WHERE order_no=o.order_no) FROM cocoflash_purchase_order o JOIN cocoflash_mock_sale s ON s.order_no=o.order_no WHERE o.order_no='%s'"%no)==before
print('Warehouse trace: two orders, exact lot, pagination, permissions and incomplete recovery passed')
