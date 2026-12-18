#!/usr/bin/env python3
"""Create, pay and read a three-box order in an isolated synthetic store."""
import json
import os
import re
import subprocess
from urllib.error import HTTPError
from urllib.parse import quote, urlparse
from urllib.request import Request, urlopen

base = os.environ['BUYER_API_URL'].rstrip('/')
database = os.environ['BUYER_API_DATABASE']
if urlparse(base).hostname != '127.0.0.1' or not re.fullmatch(r'buyer_pay_[a-z0-9_]+', database):
    raise SystemExit('Shipment acceptance requires an isolated synthetic payment database')


def call(path, method='GET', body=None, token=None, tenant='1'):
    headers = {'tenant-id': tenant, 'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    request = Request(base + path, data=None if body is None else json.dumps(body).encode(), method=method, headers=headers)
    try:
        with urlopen(request, timeout=25) as response:
            return json.load(response)
    except HTTPError as response:
        try:
            return json.load(response)
        except ValueError:
            return {'code': response.code}


def ok(value, stage):
    if value.get('code') != 0:
        raise AssertionError(stage + ' failed with code ' + str(value.get('code')))
    return value['data']


def check(condition, stage):
    if not condition:
        raise AssertionError('Shipment case failed: ' + stage)


def sql(statement):
    command = [os.environ['ORDER_MYSQL_BIN'], '--defaults-file=' + os.environ['ORDER_MYSQL_DEFAULTS'],
               '--no-login-paths', '--protocol=TCP', '--host=127.0.0.1', '--port=' + os.environ['ORDER_MYSQL_PORT'],
               '--batch', '--skip-column-names', database]
    result = subprocess.run(command, input=statement, text=True, capture_output=True)
    if result.returncode:
        raise AssertionError('Shipment synthetic fixture database operation failed')
    return result.stdout.strip()


def login(path, data):
    return ok(call(path, 'POST', data), 'login')['accessToken']

password = os.environ['BUYER_API_PASSWORD']
admin = login('/admin-api/system/auth/login', {'username': 'admin', 'password': password})
member = login('/app-api/member/auth/login', {'mobile': os.environ['ORDER_MOBILE_1'], 'password': password})
other = login('/app-api/member/auth/login', {'mobile': os.environ['ORDER_MOBILE_2'], 'password': password})
address = ok(call('/app-api/address/list?page=1&limit=50', token=member), 'member address')[0]['id']
page = ok(call('/admin-api/product/cocoflash/page?pageNo=1&pageSize=100', token=admin), 'staff product lookup')
product = next(p for p in page['list'] if p['sourceCode'] == 'TEST-A')
sku = next(s['id'] for s in product['skus'] if s['erpSkuCode'] == 'TEST-A01')
quoted = ok(call('/app-api/order/cocoflash/quote', 'POST',
                 {'addressId': address, 'lines': [{'skuId': sku, 'boxes': 3}]}, member), 'three-box quote')
check(quoted['snapshot']['canSubmit'] and quoted['snapshot']['boxes'] == 3, 'three-box quote eligibility')
order = ok(call('/app-api/order/cocoflash/submit', 'POST',
                {'quoteId': quoted['quoteId'], 'submissionKey': 'shipment-acceptance-original-1','retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'}, member), 'order submit')
no = order['orderNo']
check(isinstance(no, str) and bool(re.fullmatch(r'[1-9][0-9]{0,18}', no)), 'new order number is a decimal string')
check(order['state'] == 'WAIT_PAY' and order['canPay'], 'entire order locked before payment')
center = '/app-api/order/cocoflash/center'


def center_detail():
    return ok(call(center + '/detail?orderNo=' + no, token=member), 'center detail')


unpaid = center_detail()
check(unpaid['category'] == 'PAY' and not unpaid.get('payment') and not unpaid['canConfirm'], 'unpaid center')
payment = ok(call('/app-api/order/cocoflash/payment/prepare', 'POST', {'orderNo': no}, member), 'payment prepare')
check(payment['mode'] == 'LOCAL_SIMULATOR' and payment['amountFen'] == order['snapshot']['totalFen'], 'merchant payment amount')
confirmed = ok(call('/app-api/order/cocoflash/payment/mock-confirm', 'POST',
                    {'orderNo': no, 'requestId': payment['requestId']}, member), 'mock payment')
check(confirmed['state'] == 'PAID_WAIT_WAREHOUSE' and bool(confirmed['paidAt']) and bool(confirmed['handoffNo']), 'paid original accepted by warehouse')
repeated = ok(call('/app-api/order/cocoflash/payment/mock-confirm', 'POST',
                   {'orderNo': no, 'requestId': payment['requestId']}, member), 'duplicate payment')
check(repeated['state'] == 'PAID_WAIT_WAREHOUSE', 'duplicate payment stays on same original')
counts = sql("SELECT (SELECT COUNT(*) FROM cocoflash_mock_wechat_trade WHERE order_no='" + no + "'),"
             "(SELECT COUNT(*) FROM cocoflash_payment_receipt WHERE order_no='" + no + "'),"
             "(SELECT COUNT(*) FROM cocoflash_mock_handoff WHERE order_no='" + no + "'),"
             "(SELECT COUNT(*) FROM cocoflash_mock_sale WHERE order_no='" + no + "')")
check(counts == '1\t1\t1\t1', 'one trade, receipt, handoff and original sale')


def read(token):
    return call('/app-api/order/cocoflash/shipment?orderNo=' + quote(no), token=token)


def good():
    return ok(read(member), 'shipment readback')


check(read(other).get('code') != 0, 'other member cannot read shipment')
handoff = sql("SELECT handoff_no FROM cocoflash_mock_handoff WHERE state='ACCEPTED' AND order_no='" + no + "'")
check(bool(re.fullmatch(r'[0-9a-f]{32}', handoff)) and handoff == confirmed['handoffNo'], 'same accepted handoff')
line = sql("SELECT line_id FROM cocoflash_purchase_order_line WHERE order_no='" + no + "'")
check(bool(re.fullmatch(r'[0-9a-f]{32}', line)) and line == order['lines'][0]['lineId'], 'same original order line')
before = sql("SELECT state FROM cocoflash_purchase_order WHERE order_no='" + no + "'")
check(good()['state'] == 'UNKNOWN', 'missing warehouse job is unknown')
check(sql("SELECT COUNT(*) FROM cocoflash_mock_shipment_job WHERE order_no='" + no + "'") == '0', 'new job fixture is empty')
sql("INSERT INTO cocoflash_mock_shipment_job VALUES ('%s','%s',1)" % (no, handoff))
check(good()['state'] == 'NOT_SHIPPED', 'complete empty job is not shipped')


# The existing history below uses fixed dates. Use a new, chronological dispatch
# on this original before that history is recorded, with no signature or pickup.
def center_cases():
    from concurrent.futures import ThreadPoolExecutor

    def action(name, body, actor=member):
        return call(center + '/' + name, 'POST', {'orderNo': no, **body}, actor)

    def rejects(name, body, why, actor=member):
        result = action(name, body, actor)
        check(result.get('code') == 400, why)

    def page(filter_name, query=no, number=1, actor=member):
        path = center + '?pageSize=1&page=%d&filter=%s&q=%s' % (number, filter_name, quote(query))
        return ok(call(path, token=actor), 'center list ' + filter_name)

    def dispatch(parcel, count):
        sql("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at) "
            "SELECT '%s',order_no,handoff_no,'mock','%s',accepted_at FROM cocoflash_mock_handoff WHERE order_no='%s'" % (parcel, parcel, no))
        sql("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) "
            "SELECT '%s',order_line_id,erp_instance,erp_sku_id,%d,'lot' FROM cocoflash_mock_sale_line WHERE order_no='%s'" % (parcel, count, no))

    first, second = 'center-first-' + no, 'center-second-' + no
    rating = {'score': 5, 'comment': '合适'}
    dispatch(first, 1)
    partial = center_detail()
    check(partial['category'] == 'SHIP' and not partial['canConfirm'] and not partial.get('confirmationShipment') and '部分' in partial['statusText'], 'partial stays in awaiting dispatch')
    rejects('confirm', {'shipmentVersion': 'a' * 64}, 'partial cannot confirm')
    dispatch(second, 2)
    sent = center_detail()
    check(sent['category'] == 'RECEIVE' and sent['canConfirm'] and not sent['canReview'], 'full unsigned shipment')
    shown = sent['confirmationShipment']
    check(shown['orderNo'] == no and shown['state'] == 'SHIPPED' and shown['shippedBoxes'] == 3
          and {p['trackingNo'] for p in shown['packages']} == {first, second}, 'confirmation shows same original split dispatch')
    version = sent['shipmentVersion']
    check(bool(re.fullmatch(r'[a-f0-9]{64}', version)), 'dispatch token')
    receipt = {'shipmentVersion': version}
    proof = sent['payment']
    check(proof == {'amountFen': payment['amountFen'], 'paidAt': confirmed['paidAt'], 'channel': 'LOCAL_SIMULATOR',
                    'transactionId': sql("SELECT transaction_id FROM cocoflash_payment_receipt WHERE order_no='%s'" % no)}
          and proof['transactionId'] != payment['requestId'], 'verified payment reference and exact public fields')
    check(call(center + '/detail?orderNo=' + no, token=other).get('code') == 400, 'foreign order hidden')
    check(call(center + '/detail?orderNo=' + no, token=member, tenant='122').get('code') != 0, 'foreign tenant hidden')
    check(page('ALL', actor=other)['total'] == 0, 'foreign member list')
    check(page('ALL')['counts'] == dict(ALL=1, PAY=0, SHIP=0, RECEIVE=1, REVIEW=0, AFTER_SALE=0, CLOSED=0),
          'seven counts for matching original')
    check(page('RECEIVE', number=2)['total'] == 1 and not page('RECEIVE', number=2)['list'], 'count before page')
    check(page('RECEIVE', order['lines'][0]['displayName'])['total'] >= 1, 'product search')
    for value in order['lines'][0]['values'].values():
        check(page('RECEIVE', value)['total'] >= 1, 'specification search')
    rejects('review', rating, 'no automatic review')
    rejects('confirm', receipt, 'foreign receipt', other)
    rejects('confirm', {'shipmentVersion': 'b' * 64}, 'guessed version')
    sql("UPDATE cocoflash_mock_parcel SET tracking_no='new-tracking' WHERE parcel_id='%s'" % second)
    changed = center_detail()
    check(changed['shipmentVersion'] != version and {p['trackingNo'] for p in changed['confirmationShipment']['packages']}
          == {first, 'new-tracking'}, 'different dispatch version and attached waybills')
    rejects('confirm', receipt, 'stale dispatch version')
    sql("UPDATE cocoflash_mock_parcel SET tracking_no=parcel_id WHERE parcel_id='%s'" % second)
    # Move acceptance one millisecond after the two dispatches, keeping their original version.
    sql("UPDATE cocoflash_mock_handoff SET accepted_at=accepted_at+INTERVAL 1000 MICROSECOND WHERE order_no='%s'" % no)
    early = center_detail()
    check(not early['canConfirm'] and not early.get('confirmationShipment'), 'dispatch before accepted handoff')
    rejects('confirm', receipt, 'unchanged version with impossible handoff chronology')
    sql("UPDATE cocoflash_mock_handoff SET accepted_at=accepted_at-INTERVAL 1000 MICROSECOND WHERE order_no='%s'" % no)
    sql("UPDATE cocoflash_mock_shipment_job SET read_complete=0 WHERE order_no='%s'" % no)
    rejects('confirm', receipt, 'missing source')
    sql("UPDATE cocoflash_mock_shipment_job SET read_complete=1 WHERE order_no='%s'" % no)
    sql("UPDATE cocoflash_payment_receipt SET amount_fen=amount_fen+1 WHERE order_no='%s'" % no)
    broken = center_detail()
    check(not broken.get('payment') and not broken['order'].get('paidAt') and not broken['canConfirm'], 'mismatched ledger')
    rejects('confirm', receipt, 'missing paired receipt')
    sql("UPDATE cocoflash_payment_receipt SET amount_fen=amount_fen-1 WHERE order_no='%s'" % no)
    sql("UPDATE cocoflash_purchase_order SET cancel_requested=1 WHERE order_no='%s'" % no)
    rejects('confirm', receipt, 'cancellation')
    sql("UPDATE cocoflash_purchase_order SET cancel_requested=0 WHERE order_no='%s'" % no)
    sql("INSERT INTO cocoflash_after_sale(after_sale_no,order_no,tenant_id,member_id,request_key,request_hash,remedy,reason_code,details,state,reserved_fen,refund_no,created_at,updated_at) "
        "SELECT MD5(order_no),order_no,tenant_id,member_id,CONCAT('center-',order_no),SHA2(order_no,256),'REFUND_ONLY','OTHER','fixture','WAIT_STAFF',1,MD5(order_no),created_at,updated_at FROM cocoflash_purchase_order WHERE order_no='%s'" % no)
    check(page('AFTER_SALE')['total'] == page('ALL')['total'] == 1, 'after-sale overlaps original')
    rejects('confirm', receipt, 'open dispute')
    sql("DELETE FROM cocoflash_after_sale WHERE order_no='%s' AND after_sale_no=MD5(order_no)" % no)
    with ThreadPoolExecutor(max_workers=2) as workers:
        receipts = list(workers.map(lambda _: ok(action('confirm', receipt), 'concurrent receipt'), range(2)))
    check(receipts[0]['confirmedAt'] == receipts[1]['confirmedAt'] and all(x['canReview'] and not x['canConfirm'] and x['confirmationShipment'] == shown for x in receipts),
          'one explicit receipt before review')
    check(page('REVIEW')['total'] == 1 and page('RECEIVE')['total'] == 0, 'review tab')
    rejects('confirm', {'shipmentVersion': 'c' * 64}, 'different receipt replay')
    rejects('review', rating, 'foreign review', other)
    for score in (0, 6, 3.5, '4', None, True):
        rejects('review', {'score': score}, 'invalid score')
    rejects('review', {'score': 1, 'comment': 'x' * 501}, 'comment limit')
    sql("UPDATE cocoflash_mock_parcel SET tracking_no='new-tracking' WHERE parcel_id='%s'" % second)
    rejects('review', rating, 'changed shipment after confirmation')
    sql("UPDATE cocoflash_mock_parcel SET tracking_no=parcel_id WHERE parcel_id='%s'" % second)
    with ThreadPoolExecutor(max_workers=2) as workers:
        reviews = list(workers.map(lambda _: ok(action('review', rating), 'concurrent review'), range(2)))
    check(all(x['review'] == rating and x['category'] == 'DONE' and not x.get('confirmationShipment') for x in reviews), 'one private review')
    rejects('review', {'score': 4, 'comment': '合适'}, 'changed score')
    rejects('review', {'score': 5, 'comment': 'changed'}, 'changed comment')
    check(center_detail()['review'] == rating and page('REVIEW')['total'] == 0, 'review persists')
    check(sql("SELECT COUNT(*) FROM cocoflash_buyer_receipt WHERE order_no='%s'" % no) == '1', 'one durable row')
    check(sql("SELECT COUNT(*) FROM cocoflash_mock_parcel WHERE order_no='%s' AND signed_at IS NOT NULL" % no) == '0', 'no signature inferred')
    check(sql("SELECT COUNT(*) FROM cocoflash_shipment_proven WHERE order_no='%s'" % no) == '1', 'empty shipment cache retained')
    sql("DELETE FROM cocoflash_mock_parcel_line WHERE parcel_id IN ('%s','%s')" % (first, second))
    sql("DELETE FROM cocoflash_mock_parcel WHERE parcel_id IN ('%s','%s')" % (first, second))
    print('Order center HTTP: scoped filters, payment evidence, dispatch, concurrent receipt and private rating passed')


center_cases()

empty, p1, p2 = ('gate-empty-' + no, 'gate-first-' + no, 'gate-second-' + no)
sql("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no) VALUES ('%s','%s','%s')" % (empty, no, handoff))
check(good()['state'] == 'NOT_SHIPPED' and not good()['packages'], 'empty prepackage is not a shipment')
sql("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at,signed_at) VALUES ('%s','%s','%s','test','way-1','2026-12-01 10:00:00','2026-12-01 11:00:00','2026-12-02 12:00:00')" % (p1, no, handoff))
sql("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) SELECT '%s',order_line_id,erp_instance,erp_sku_id,1,'lot-a' FROM cocoflash_mock_sale_line WHERE order_no='%s'" % (p1, no))
a = good()
check((a['state'], a['orderedBoxes'], a['shippedBoxes'], a['outstandingBoxes']) == ('PARTIAL', 3, 1, 2), 'one of three boxes remains partial')
check(len(a['packages']) == 1 and a['packages'][0]['trackingNo'] == 'way-1' and isinstance(a['packages'][0]['signedAt'], int), 'first package tracking and signed time')
check(good() == a, 'first package replay')
sql("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at,signed_at) VALUES ('%s','%s','%s','test','way-2','2026-12-03 10:00:00','2026-12-03 11:00:00','2026-12-04 12:00:00')" % (p2, no, handoff))
sql("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) SELECT '%s',order_line_id,erp_instance,erp_sku_id,2,'lot-b' FROM cocoflash_mock_sale_line WHERE order_no='%s'" % (p2, no))
b = good()
check((b['state'], b['orderedBoxes'], b['shippedBoxes'], b['outstandingBoxes']) == ('SHIPPED', 3, 3, 0), 'all three boxes shipped')
check(len(b['packages']) == 2 and {p['trackingNo'] for p in b['packages']} == {'way-1', 'way-2'}, 'two distinct tracking numbers')
check(b['packages'][0]['signedAt'] != b['packages'][1]['signedAt'], 'distinct package signature times')
check(good() == b, 'two-package replay')
sql("UPDATE cocoflash_mock_shipment_job SET read_complete=0 WHERE order_no='%s'" % no)
check(good()['shippedBoxes'] == 3 and bool(good()['incompleteReason']), 'missing page retains last confirmed evidence')
sql("UPDATE cocoflash_mock_shipment_job SET read_complete=1 WHERE order_no='%s'" % no)
sql("UPDATE cocoflash_mock_parcel_line SET lot=NULL WHERE parcel_id='%s'" % p2)
check(bool(good()['incompleteReason']), 'missing lot requires verification')
sql("UPDATE cocoflash_mock_parcel_line SET lot='lot-b' WHERE parcel_id='%s'" % p2)
check(good() == b, 'lot recovery')
sql("UPDATE cocoflash_mock_parcel SET handoff_no='wrong' WHERE parcel_id='%s'" % p2)
check(bool(good()['incompleteReason']), 'wrong handoff requires verification')
sql("UPDATE cocoflash_mock_parcel SET handoff_no='%s' WHERE parcel_id='%s'" % (handoff, p2))
check(good() == b, 'handoff recovery')
sql("UPDATE cocoflash_mock_parcel SET tracking_no='way-1' WHERE parcel_id='%s'" % p2)
check(bool(good()['incompleteReason']), 'duplicate tracking requires verification')
sql("UPDATE cocoflash_mock_parcel SET tracking_no='way-2' WHERE parcel_id='%s'" % p2)
check(good() == b, 'tracking recovery')
sql("DELETE FROM cocoflash_mock_parcel_line WHERE parcel_id='%s'" % p2)
check(bool(good()['incompleteReason']), 'missing package lines require verification')
sql("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) SELECT '%s',order_line_id,erp_instance,erp_sku_id,4,'lot-b' FROM cocoflash_mock_sale_line WHERE order_no='%s'" % (p2, no))
check(bool(good()['incompleteReason']), 'over-shipment requires verification')
sql("UPDATE cocoflash_mock_parcel_line SET boxes=2 WHERE parcel_id='%s'" % p2)
check(good() == b, 'quantity recovery')
check(sql("SELECT state FROM cocoflash_purchase_order WHERE order_no='%s'" % no) == before, 'shipment lookup preserves order state')
print('Shipment HTTP: paid three-box original, partial and full packages, tracking, ownership and recovery passed')
