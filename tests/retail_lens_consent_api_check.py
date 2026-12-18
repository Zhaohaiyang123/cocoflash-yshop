#!/usr/bin/env python3
"""Exercise retail notice on the isolated normal HTTP order API."""
import json, os, re, subprocess, uuid
from urllib.request import Request, urlopen
from urllib.error import HTTPError
from urllib.parse import urlparse
base=os.environ['BUYER_API_URL'].rstrip('/'); database=os.environ['BUYER_API_DATABASE']
if urlparse(base).hostname!='127.0.0.1' or not database.startswith('buyer_pay_'): raise SystemExit('Requires isolated buyer_pay loopback fixture')
def call(path,method='GET',body=None,token=None):
    headers={'tenant-id':'1','Content-Type':'application/json'}
    if token: headers['Authorization']='Bearer '+token
    req=Request(base+path,data=None if body is None else json.dumps(body).encode(),method=method,headers=headers)
    try:
        with urlopen(req,timeout=25) as response: return json.load(response)
    except HTTPError as response:
        try: return json.load(response)
        except ValueError: return {'code':response.code}
def ok(result,stage):
    assert result.get('code')==0, stage+': '+str(result.get('msg') or result.get('code'))
    return result['data']
def query(sql):
    cmd=[os.environ['ORDER_MYSQL_BIN'],'--defaults-file='+os.environ['ORDER_MYSQL_DEFAULTS'],'--no-login-paths','--protocol=TCP','--host=127.0.0.1','--port='+os.environ['ORDER_MYSQL_PORT'],'--batch','--skip-column-names',database]
    result=subprocess.run(cmd,input=sql,text=True,capture_output=True)
    if result.returncode: raise AssertionError('isolated readback failed')
    return result.stdout.strip()
pw=os.environ['BUYER_API_PASSWORD']
def login(path,body):return ok(call(path,'POST',body),'login')['accessToken']
admin=login('/admin-api/system/auth/login',{'username':'admin','password':pw})
retail=login('/app-api/member/auth/login',{'mobile':os.environ['ORDER_MOBILE_1'],'password':pw})
other=login('/app-api/member/auth/login',{'mobile':os.environ['ORDER_MOBILE_2'],'password':pw})
addresses=ok(call('/app-api/address/list?page=1&limit=50',token=retail),'address'); address=addresses[0]['id']
page=ok(call('/admin-api/product/cocoflash/page?pageNo=1&pageSize=100',token=admin),'catalog')
products={p['sourceCode']:p for p in page['list']}
lens=next(x['id'] for x in products['TEST-A']['skus'] if x['erpSkuCode']=='TEST-A01')
accessory=next(x['id'] for x in products['TEST-C']['skus'] if x['erpSkuCode']=='TEST-C01')
def quote(sku,token=retail,addr=address): return ok(call('/app-api/order/cocoflash/quote','POST',{'addressId':addr,'lines':[{'skuId':sku,'boxes':1}]},token),'quote')
def submit(q,key,token=retail,**fields): return call('/app-api/order/cocoflash/submit','POST',{'quoteId':q,'submissionKey':key,**fields},token)
def count():return query('SELECT COUNT(*) FROM cocoflash_purchase_order')+' / '+query('SELECT COUNT(*) FROM cocoflash_mock_sale')
serial=uuid.uuid4().hex[:12]
q=quote(lens);notice=q['retailNotice'];assert notice['policy']=='REQUIRED' and notice['version']=='retail-lens-v1' and '质量问题' in notice['text']
before=count();key='notice-'+serial
assert submit(q['quoteId'],key).get('code')!=0 and count()==before
assert submit(q['quoteId'],key,retailNoticeAccepted=False,retailNoticeVersion=notice['version']).get('code')!=0 and count()==before
assert submit(q['quoteId'],key,retailNoticeAccepted=True,retailNoticeVersion='wrong').get('code')!=0 and count()==before
assert submit(q['quoteId'],key,token=other,retailNoticeAccepted=True,retailNoticeVersion=notice['version']).get('code')!=0 and count()==before
created=ok(submit(q['quoteId'],key,retailNoticeAccepted=True,retailNoticeVersion=notice['version']),'accepted order');no=created['orderNo'];assert re.fullmatch(r'[1-9][0-9]{0,18}',no)
proof=created['retailLensConsent'];assert proof['quoteId']==q['quoteId'] and proof['version']==notice['version'] and proof['text']==notice['text'] and proof['acceptedAt']
again=ok(submit(q['quoteId'],key),'old-client replay');assert again['orderNo']==no and again['retailLensConsent']==proof
assert call('/app-api/order/cocoflash/detail?orderNo='+no,token=other).get('code')!=0
staff=ok(call('/admin-api/order/cocoflash/desk/search?kind=MALL&value='+no,token=admin),'staff');assert staff[0]['retailLensConsent']==proof
ok(call('/app-api/order/cocoflash/cancel','POST',{'orderNo':no},retail),'cancel')
q=quote(accessory);assert q['retailNotice']['policy']=='NONE';o=ok(submit(q['quoteId'],'accessory-'+serial),'accessory order');assert o['retailLensConsent'] is None;ok(call('/app-api/order/cocoflash/cancel','POST',{'orderNo':o['orderNo']},retail),'cancel accessory')
store=login('/app-api/member/auth/login',{'mobile':os.environ['QUOTE_MOBILE_2'],'password':pw})
other_addresses=ok(call('/app-api/address/list?page=1&limit=50',token=store),'store address')
business=quote(lens,store,other_addresses[0]['id']);assert business['snapshot']['role'] in ('STORE','WHOLESALE') and business['retailNotice']['policy']=='NONE'
biz=ok(submit(business['quoteId'],'business-'+serial,token=store),'business order');assert biz['retailLensConsent'] is None;ok(call('/app-api/order/cocoflash/cancel','POST',{'orderNo':biz['orderNo']},store),'cancel business')
product=int(products['TEST-A']['id']);q=quote(lens);query("UPDATE cocoflash_catalog_product SET retail_product_kind='UNKNOWN' WHERE product_id="+str(product))
try:
    before=count();result=ok(submit(q['quoteId'],'stale-'+serial,retailNoticeAccepted=True,retailNoticeVersion=notice['version']),'stale');assert result['code']=='QUOTE_CHANGED_BEFORE_ORDER' and not result['orderCreated'] and count()==before
    q=quote(lens);assert q['retailNotice']['policy']=='UNKNOWN';assert submit(q['quoteId'],'unknown-'+serial,retailNoticeAccepted=True,retailNoticeVersion=notice['version']).get('code')!=0 and count()==before
finally:query("UPDATE cocoflash_catalog_product SET retail_product_kind='SEALED_LENS' WHERE product_id="+str(product))
print('PASS: rejected missing/false/wrong/other member, proof and replay, staff and owner scope, accessory, stale and unknown')
