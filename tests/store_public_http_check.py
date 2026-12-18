#!/usr/bin/env python3
"""Exercise a dedicated local store publication through normal staff and guest routes."""
import json, os, re, subprocess, uuid
from pathlib import Path
from urllib.request import Request, urlopen
from urllib.error import HTTPError
from urllib.parse import urlparse

dedicated = bool(os.environ.get('STORE_PUBLIC_API'))
base = (os.environ['STORE_PUBLIC_API'] if dedicated else os.environ['CATALOG_API_URL']).rstrip('/')
database = os.environ['STORE_PUBLIC_DATABASE'] if dedicated else os.environ['CATALOG_API_DATABASE']
expected_name = r'cocoflash_upgrade_\d{8}_\d{6}' if dedicated else r'buyer_pay_[a-z0-9_]+'
endpoint = urlparse(base)
if endpoint.scheme != 'http' or endpoint.hostname != '127.0.0.1' or endpoint.port in (None, 48582) or not re.fullmatch(expected_name, database):
    raise SystemExit('A dedicated loopback synthetic test store and test database are required')
if dedicated:
    credentials = json.loads(Path(os.environ['STORE_PUBLIC_ROLES']).read_text())
    file_content = Path(os.environ['STORE_PUBLIC_IMAGE']).read_bytes()
    mysql = [os.environ['STORE_PUBLIC_MYSQL_BIN'], '--defaults-file='+os.environ['STORE_PUBLIC_MYSQL_CNF'],
             '--no-login-paths', '--protocol=TCP', '--host=127.0.0.1', '--port='+os.environ['STORE_PUBLIC_MYSQL_PORT'],
             '--batch', '--skip-column-names', database]
    query = "SELECT CONCAT(DATABASE(),':',@@port); SELECT COUNT(*) FROM cocoflash_catalog_product WHERE source_instance<>'local-synthetic';"
    response = subprocess.run(mysql,input=query,text=True,capture_output=True)
    if response.returncode or response.stdout.splitlines() != [database+':'+os.environ['STORE_PUBLIC_MYSQL_PORT'],'0']:
        raise SystemExit('The dedicated store database identity or synthetic source did not match')
else:
    credentials = {
        'editor': {'username':os.environ['CATALOG_API_USER'], 'password':os.environ['CATALOG_API_PASSWORD']},
        'other': {'username':os.environ['CATALOG_READ_USER'], 'password':os.environ['CATALOG_READ_PASSWORD']},
    }
    file_content = (Path(__file__).resolve().parents[1] / 'proto/assets/demo-products.jpg').read_bytes()

def call(path, method='GET', data=None, token=None, content_type='application/json'):
    headers = {'tenant-id':'1', 'Content-Type':content_type}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    if isinstance(data, dict):
        data = json.dumps(data, ensure_ascii=False).encode()
    try:
        with urlopen(Request(base + path, data=data, headers=headers, method=method), timeout=20) as response:
            raw = response.read()
            return json.loads(raw) if 'json' in response.headers.get('Content-Type','') else (response.status,raw)
    except HTTPError as response:
        return {'http':response.code}

def ok(response):
    assert response.get('code') == 0, response
    return response['data']

def login(account):
    return ok(call('/admin-api/system/auth/login','POST',account))['accessToken']

editor = login(credentials['editor'])
other = login(credentials['other'])
prefix = '/admin-api/product/cocoflash/store-public'
guest = '/app-api/product/cocoflash/store-public'
current = ok(call(prefix,token=editor))
if current['version'] != 0 or current['published'] is not None:
    raise SystemExit('Store public test requires a pristine synthetic store; existing publication was preserved')
if not dedicated:
    assert ok(call('/admin-api/product/cocoflash/sync-status',token=editor))['source'] == 'local-synthetic'
assert ok(call(guest)) is None
assert call(prefix,token=other).get('code') != 0
boundary = 'cf' + uuid.uuid4().hex
body = (('--' + boundary + '\r\nContent-Disposition: form-data; name="file"; filename="sample.png"\r\nContent-Type: image/png\r\n\r\n').encode() + file_content + ('\r\n--' + boundary + '--\r\n').encode())
file_id = ok(call(prefix+'/file','POST',body,editor,'multipart/form-data; boundary='+boundary))['id']
assert call(guest+'/file/'+file_id).get('http') == 404
data = {'operator':'本机演示门店','hours':'09:00–18:00','contact':'本机客服','certificates':[{'name':'演示许可','number':'DEMO-001','fileId':file_id}]}
partial = {'operator':'本机演示门店','hours':'','contact':'','certificates':[{'name':'待填写证照','number':'','fileId':''}]}
saved = ok(call(prefix+'/SAVE','PUT',{'version':0,'details':partial},editor))
assert saved['version'] == 1 and ok(call(guest)) is None
assert call(prefix+'/PUBLISH','PUT',{'version':1,'details':partial},editor).get('code') != 0
saved = ok(call(prefix+'/SAVE','PUT',{'version':1,'details':data},editor))
assert saved['version'] == 2 and ok(call(guest)) is None
assert call(prefix+'/PUBLISH','PUT',{'version':0,'details':data},editor).get('code') != 0
unknown = {**data, 'certificates':[{'name':'演示许可','number':'DEMO-001','fileId':'f'*32}]}
assert call(prefix+'/PUBLISH','PUT',{'version':2,'details':unknown},editor).get('code') != 0
published = ok(call(prefix+'/PUBLISH','PUT',{'version':2,'details':data},editor))
assert published['version'] == 3 and ok(call(guest)) == data
status, content = call(guest+'/file/'+file_id)
assert status == 200 and content == file_content
changed = {**partial, 'operator':'新草稿名称'}
saved = ok(call(prefix+'/SAVE','PUT',{'version':3,'details':changed},editor))
assert saved['version'] == 4 and ok(call(guest)) == data
withdrawn = ok(call(prefix+'/WITHDRAW','PUT',{'version':4,'details':None},editor))
assert withdrawn['version'] == 5 and ok(call(guest)) is None
assert call(guest+'/file/'+file_id).get('http') == 404
history = ok(call(prefix+'/history',token=editor))
assert [row['action'] for row in history[:5]] == ['WITHDRAW','SAVE','PUBLISH','SAVE','SAVE']
print('Store public HTTP: unpublished, authorized upload, draft, stale/reused file, publish, reload, withdraw and history passed')
