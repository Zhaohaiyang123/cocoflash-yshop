#!/usr/bin/env python3
"""Exercise real material endpoints against an isolated local synthetic catalog."""
import json
import os
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

BASE = os.environ['CATALOG_API_URL'].rstrip('/')
assert BASE.startswith('http://127.0.0.1:') and BASE != 'http://127.0.0.1:48582'
IMAGE = (Path(__file__).resolve().parents[1] / 'proto/assets/demo-products.jpg').read_bytes()
def valid_pdf():
    objects = [b'<< /Type /Catalog /Pages 2 0 R >>', b'<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
               b'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] >>']
    data = b'%PDF-1.4\n'
    offsets = [0]
    for number, body in enumerate(objects, 1):
        offsets.append(len(data))
        data += str(number).encode()+b' 0 obj\n'+body+b'\nendobj\n'
    start = len(data)
    data += b'xref\n0 4\n0000000000 65535 f \n'
    data += b''.join(f'{offset:010d} 00000 n \n'.encode() for offset in offsets[1:])
    return data+b'trailer\n<< /Size 4 /Root 1 0 R >>\nstartxref\n'+str(start).encode()+b'\n%%EOF\n'

PDF = valid_pdf()
BOUNDARY = 'CocoFlashMaterialTestBoundary'

def request(path, method='GET', data=None, token=None, content_type='application/json'):
    headers = {'tenant-id':'1'}
    if token: headers['Authorization'] = 'Bearer ' + token
    if data is not None: headers['Content-Type'] = content_type
    req = Request(BASE+path, data=data, headers=headers, method=method)
    try:
        with urlopen(req, timeout=15) as response:
            return response.status, response.read()
    except HTTPError as error:
        return error.code, error.read()

def api(path, method='GET', value=None, token=None):
    status, content = request(path, method, json.dumps(value).encode() if value is not None else None, token)
    try: data = json.loads(content)
    except ValueError: data = {}
    return status, data

def success(value):
    assert value[1].get('code') == 0, value
    return value[1]['data']

def upload(product, version, kind, content, token):
    chunks=[]
    for key,value in [('productId',str(product)),('version',str(version)),('kind',kind)]:
        chunks.append(('--'+BOUNDARY+'\r\nContent-Disposition: form-data; name="'+key+'"\r\n\r\n'+value+'\r\n').encode())
    chunks.append(('--'+BOUNDARY+'\r\nContent-Disposition: form-data; name="file"; filename="local.bin"\r\nContent-Type: application/octet-stream\r\n\r\n').encode()+content+b'\r\n')
    chunks.append(('--'+BOUNDARY+'--\r\n').encode())
    status, body = request('/admin-api/product/cocoflash/material','POST',b''.join(chunks),token,'multipart/form-data; boundary='+BOUNDARY)
    return status,json.loads(body)

token=success(api('/admin-api/system/auth/login','POST',{'username':os.environ['CATALOG_API_USER'],'password':os.environ['CATALOG_API_PASSWORD']}))['accessToken']
products=success(api('/admin-api/product/cocoflash/page?pageNo=1&pageSize=100',token=token))['list']
lens=next(x for x in products if x['sourceCode']=='TEST-A')
other=next(x for x in products if x['sourceCode']=='TEST-B')
assert lens['status'] in ('ON_SALE','PARTIAL')
product=lens['id']; version=lens['version']
before=success(api('/admin-api/product/cocoflash/history?id='+str(product),token=token))
assert upload(product,version,'REGISTRATION',PDF,None)[1].get('code') != 0
reader = success(api('/admin-api/system/auth/login','POST',{'username':os.environ['CATALOG_READ_USER'],
                                                          'password':os.environ['CATALOG_READ_PASSWORD']}))['accessToken']
assert success(api('/admin-api/product/cocoflash/history?id='+str(product),token=reader)) == before
assert upload(product,version,'REGISTRATION',PDF,reader)[1].get('code') != 0
image_upload=success(upload(product,version,'IMAGE',IMAGE,token))
doc_upload=success(upload(product,version,'REGISTRATION',PDF,token))
image=image_upload['url']; doc=doc_upload['url']
image_id=image_upload['id']; doc_id=doc_upload['id']
assert image_upload['kind']=='IMAGE' and image_upload['mediaType']=='image/jpeg' and image.endswith('/'+image_id)
assert doc_upload['kind']=='REGISTRATION' and doc_upload['mediaType']=='application/pdf' and doc.endswith('/'+doc_id)
assert request(image)[0]==404 and request(doc)[0]==404
staff='/admin-api/product/cocoflash/material/'+doc_id+'?productId='+str(product)+'&kind=REGISTRATION'
assert request(staff,token=token)==(200,PDF)
assert request(staff.replace('productId='+str(product),'productId='+str(other['id'])),token=token)[0]==404
assert upload(product,version,'IMAGE',b'<svg/>',token)[1].get('code') != 0
assert upload(product,version,'REGISTRATION',b'%PDF-1.7 fake text',token)[1].get('code') != 0
unchanged=success(api('/admin-api/product/cocoflash/detail?id='+str(product),token=token))
assert unchanged['version']==version and unchanged['image']==lens['image'] and unchanged['registration']==lens['registration']
assert success(api('/admin-api/product/cocoflash/history?id='+str(product),token=token)) == before
assert upload(product,version-1,'IMAGE',IMAGE,token)[1].get('code') != 0
edit={'id':product,'version':version,'displayName':lens['displayName'],'description':lens['description'],'image':image,
      'category':lens['category'],'sort':lens['sort'],'registration':dict(lens['registration'],documentUrl=doc),
      'prices':[{'skuId':s['id'],**s['prices']} for s in lens['skus']]}
edit['prices'][0]['retailFen'] = 7777
changed=success(api('/admin-api/product/cocoflash/presentation','PUT',edit,token))
assert changed['version']==version+1
assert request(image)==(200,IMAGE) and request(doc)==(200,PDF)
for url, mime, disposition in [(image,'image/jpeg','inline'),(doc,'application/pdf','attachment')]:
    with urlopen(BASE+url,timeout=10) as response:
        assert response.headers.get_content_type()==mime
        assert response.headers.get('Content-Disposition')==disposition
        assert response.headers.get('X-Content-Type-Options')=='nosniff'
public=success(api('/app-api/product/cocoflash/catalog'))
item=next(x for x in public if x['id']==product)
assert item['image']==image and item['registration']['documentUrl']==doc
history=success(api('/admin-api/product/cocoflash/history?id='+str(product),token=token))
assert len(history)==len(before)+1
entry=history[0]
old=entry['before'];new=entry['after']
assert entry['actorId'] and entry['action']=='PRESENTATION'
assert old['version']==version and new['version']==version+1
assert entry['previousVersion']==version and entry['newVersion']==version+1 and entry['productId']==product
assert 'T' in entry['createdAt']
assert new['skus'][0]['prices']['retailFen']==7777
assert new['registration']['documentUrl']==doc
assert api('/admin-api/product/cocoflash/presentation','PUT',edit,token)[1].get('code')==409
assert len(success(api('/admin-api/product/cocoflash/history?id='+str(product),token=token)))==len(history)
second_pdf=PDF+b'\n% second synthetic version\n'
second=success(upload(product,changed['version'],'REGISTRATION',second_pdf,token))
edit['version']=changed['version']
edit['registration']=dict(edit['registration'],documentUrl=second['url'])
changed=success(api('/admin-api/product/cocoflash/presentation','PUT',edit,token))
assert request(doc)[0]==404 and request(second['url'])==(200,second_pdf)
assert request(staff,token=token)==(200,PDF)
history=success(api('/admin-api/product/cocoflash/history?id='+str(product),token=token))
assert history[0]['before']['registration']['documentUrl']==doc
assert history[0]['after']['registration']['documentUrl']==second['url']
sku=[s['id'] for s in changed['skus'] if s['published']]
off=success(api('/admin-api/product/cocoflash/publication','PUT',{'id':product,'version':changed['version'],'skuIds':sku,'published':False},token))
assert request(image)[0]==404 and request(second['url'])[0]==404
history2=success(api('/admin-api/product/cocoflash/history?id='+str(product),token=token))
assert len(history2)==len(history)+1 and history2[0]['action']=='PUBLICATION'
assert success(api('/admin-api/product/cocoflash/detail?id='+str(product),token=token))['version']==off['version']
print('PASS real upload, draft/public access, tenant and role checks, source-path isolation, history, stale write and withdrawal')
