#!/usr/bin/env python3
"""Exercise the ordinary buyer application flow against a disposable local service."""
import json
import os
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from urllib.parse import urlparse

base = os.environ['BUYER_API_URL'].rstrip('/')
parsed = urlparse(base)
if parsed.scheme != 'http' or parsed.hostname != '127.0.0.1' or not os.environ.get('BUYER_API_DATABASE', '').startswith('buyer_'):
    raise SystemExit('The buyer HTTP test requires an explicitly named isolated loopback service')

def call(path, method='GET', body=None, token=None, content_type='application/json'):
    headers = {'tenant-id': '1', 'Content-Type': content_type}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    data = json.dumps(body).encode() if isinstance(body, dict) else body
    request = Request(base + path, data=data, method=method, headers=headers)
    try:
        with urlopen(request, timeout=12) as response:
            return response.status, response.read()
    except HTTPError as response:
        return response.code, response.read()

def result(path, method='GET', body=None, token=None):
    status, raw = call(path, method, body, token)
    try:
        value = json.loads(raw)
    except ValueError:
        raise AssertionError('Expected a business response, HTTP ' + str(status))
    return value

def ok(value):
    if value.get('code') != 0:
        raise AssertionError('Unsuccessful business request, code ' + str(value.get('code')))
    return value.get('data')

def login(path, credentials):
    return ok(result(path, 'POST', credentials))['accessToken']

password = os.environ['BUYER_API_PASSWORD']
admin = login('/admin-api/system/auth/login', {'username': 'admin', 'password': password})
read = login('/admin-api/system/auth/login', {'username': os.environ['CATALOG_READ_USER'], 'password': password})

def menu_components(menus):
    return [item.get('component') for item in menus for _ in (0,)] + [
        component for item in menus for component in menu_components(item.get('children') or [])]
admin_menus = ok(result('/admin-api/system/auth/get-permission-info', token=admin))['menus']
read_menus = ok(result('/admin-api/system/auth/get-permission-info', token=read))['menus']
assert menu_components(admin_menus).count('member/cocoflash/qualification/index') == 1, 'Qualification page missing or duplicated in admin route tree'
assert 'member/cocoflash/qualification/index' not in menu_components(read_menus), 'Unrelated product reader gained qualification page'
members = [login('/app-api/member/auth/login', {'mobile': mobile, 'password': password})
           for mobile in (os.environ['BUYER_MOBILE_1'], os.environ['BUYER_MOBILE_2'], os.environ['BUYER_MOBILE_3'])]
app = '/app-api/member/cocoflash/'
staff = '/admin-api/member/cocoflash/qualification/'
assert all(ok(result(app + 'buyer', token=member))['role'] == 'RETAIL' for member in members)
assert result(staff + 'page', token=read).get('code') != 0

image = (Path(__file__).resolve().parents[1] / 'proto/assets/demo-products.jpg').read_bytes()
boundary = 'LocalBuyerFixtureBoundary'
content = (('--' + boundary + '\r\nContent-Disposition: form-data; name="file"; filename="proof.jpg"\r\n'
            'Content-Type: image/jpeg\r\n\r\n').encode() + image + ('\r\n--' + boundary + '--\r\n').encode())
proofs = []
for member in members:
    _, raw = call(app + 'proof', 'POST', content, member, 'multipart/form-data; boundary=' + boundary)
    proofs.append(ok(json.loads(raw))['id'])
ticket = ok(result(app + 'proof/' + proofs[0] + '/ticket', 'POST', {}, members[0]))['ticket']
assert call(app + 'proof/view?ticket=' + ticket, token=members[0])[1] == image
assert call(app + 'proof/view?ticket=' + ticket, token=members[1])[0] == 404

def request(version, role, name, code, proof):
    return {'version': version, 'role': role, 'businessName': name, 'businessCode': code,
            'contactName': 'Fixture Contact', 'contactPhone': '13900006121',
            'businessScope': 'Test contact lens business', 'validUntil': '2099-12-31', 'proofId': proof}

def review(app_id, version, decision, subject=None):
    return {'id': app_id, 'version': version, 'decision': decision, 'reason': 'Need corrected evidence',
            'existingSubjectId': subject, 'verifiedIdentity': True, 'verifiedScope': True}

partial = request(0, 'WHOLESALE', 'Fixture Wholesale', 'TEST-0001', None)
partial.update({'businessScope': '', 'validUntil': None})
first = ok(result(app + 'application', 'POST', partial, members[0]))
first_id = first['id']
assert first['state'] == 'PENDING' and first['validUntil'] is None and isinstance(first['updatedAt'], str)
assert result(staff + 'review', 'PUT', review(first['id'], 1, 'APPROVE'), admin)['code'] != 0
assert ok(result(app + 'buyer', token=members[0]))['role'] == 'RETAIL'
assert result(staff + 'review', 'PUT', review(first_id, 0, 'APPROVE'), admin)['code'] != 0
ok(result(staff + 'review', 'PUT', review(first_id, 1, 'RETURN'), admin))
assert ok(result(app + 'application/mine', token=members[0]))['reason']
ok(result(app + 'application', 'POST', request(2, 'WHOLESALE', 'Fixture Wholesale', 'test0001', proofs[0]), members[0]))
approved = ok(result(staff + 'review', 'PUT', review(first_id, 3, 'APPROVE'), admin))
assert approved['state'] == 'APPROVED'
assert ok(result(app + 'buyer', token=members[0]))['role'] == 'WHOLESALE'
assert len(approved['history']) == 4
ok(result(staff + 'suspend', 'PUT', {'id': first_id, 'version': 4, 'reason': 'Fixture expiry'}, admin))
assert ok(result(app + 'buyer', token=members[0]))['role'] == 'RETAIL'

archive = ok(result(staff + 'archive', 'POST',
    {'businessName':'Fixture Original Store','businessCode':'OLD-0002','role':'STORE','validUntil':'2099-12-30','businessScope':'Contact lenses'}, admin))
_, raw = call(staff + 'archive/' + archive + '/proof', 'POST', content, admin, 'multipart/form-data; boundary=' + boundary)
archived_proof = ok(json.loads(raw))['id']
assert len(ok(result(staff + 'archive/' + archive + '/proofs', token=admin))) == 1
incomplete = request(0,'STORE','Wrong Name','old0002',None)
incomplete.update({'businessScope':'', 'validUntil':None})
second = ok(result(app + 'application', 'POST', incomplete, members[1]))
assert result(staff + 'review', 'PUT', review(second['id'],1,'APPROVE',archive),admin)['code'] != 0
assert ok(result(app + 'application/mine',token=members[1]))['state'] == 'PENDING'
ok(result(staff + 'review','PUT',review(second['id'],1,'RETURN'),admin))
incomplete = request(2,'STORE','Fixture Original Store','old0002',None)
incomplete.update({'businessScope':'Contact lenses', 'validUntil':'2099-12-31'})
ok(result(app + 'application','POST',incomplete,members[1]))
assert result(staff + 'review','PUT',review(second['id'],3,'APPROVE',archive),admin)['code'] != 0
ok(result(staff + 'review','PUT',review(second['id'],3,'RETURN'),admin))
incomplete = request(4,'STORE','Fixture Original Store','old0002',None)
incomplete.update({'businessScope':'', 'validUntil':None})
ok(result(app + 'application','POST',incomplete,members[1]))
ok(result(staff + 'review','PUT',review(second['id'],5,'APPROVE',archive),admin))
assert ok(result(app + 'buyer',token=members[1]))['role'] == 'STORE'
assert ok(result(app + 'buyer',token=members[1]))['validUntil'] == '2099-12-30'
assert ok(result(app + 'application/mine',token=members[1]))['proofId'] == archived_proof
renewal=request(6,'STORE','Fixture Original Store','old0002',proofs[1])
renewal['businessScope']='Contact lenses'
ok(result(app + 'application','POST',renewal,members[1]))
assert result(staff + 'review','PUT',review(second['id'],7,'APPROVE'),admin)['code'] != 0
assert ok(result(app + 'buyer',token=members[1]))['role'] == 'RETAIL'
archive_ticket = ok(result(app + 'proof/' + archived_proof + '/ticket', 'POST', {}, members[1]))['ticket']
assert call(app + 'proof/view?ticket=' + archive_ticket, token=members[1])[1] == image
duplicate=ok(result(app + 'application','POST',request(0,'STORE','Different Fixture','ＴＥＳＴ－０００１',proofs[2]),members[2]))
assert result(staff + 'review','PUT',review(duplicate['id'],1,'APPROVE'),admin)['code'] != 0
assert ok(result(app + 'buyer',token=members[2]))['role'] == 'RETAIL'
print('Normal buyer workflow: 3 principals, correction, old-store binding, conflicts, role, proof and suspension passed')
