#!/usr/bin/env python3
"""Before/after phases prove one merchant refund survives an actual process restart."""
import sys
from pathlib import Path
prefix=Path(__file__).with_name('ledger_recovery_http_check.py').read_text().split("\ntry:\n marker('OK')",1)[0]
prefix=prefix.replace("ops=login_staff('order_ops',roles);finance=login_staff('finance_only',roles);product=login_staff('product_only',others);member=login_member('retail')", "member=None;ops=None;finance=None;product=None")
prefix=prefix.replace("address=ok(call('/app-api/address/list?page=1&limit=20',token=member),'address')[0]['id']", "address=None")
exec(compile(prefix,'ledger_recovery_http_check.py','exec'))
marker_file=Path(os.environ['M07_RESTART_MARKER'])
if sys.argv[1]=='before':
 member=login_member('retail');reviewer=login_staff('after_sale_staff',roles);ops=login_staff('order_ops',roles);finance=login_staff('finance_only',roles);address=ok(call('/app-api/address/list?page=1&limit=20',token=member),'address')[0]['id']
 marker('OK');sql("UPDATE cocoflash_mock_inventory SET available_boxes=100 WHERE erp_instance='local-synthetic' AND erp_sku_id='TEST-A01'")
 # Freeze a synthetic fixture clock; the stored warehouse acceptance is deliberately
 # 61 seconds before it, so this partial application cannot use the early rule.
 fixture_clock=sql("SELECT DATE_FORMAT(NOW(3),'%Y-%m-%d %H:%i:%s.%f')")
 assert re.fullmatch(r'\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{6}',fixture_clock)
 quote=post('quote',{'addressId':address,'lines':[{'skuId':201,'boxes':2}]},member);assert quote['snapshot']['canSubmit']
 order=post('submit',{'quoteId':quote['quoteId'],'submissionKey':'desk-restart-'+uuid.uuid4().hex,'retailNoticeAccepted':True,'retailNoticeVersion':'retail-lens-v1'},member)
 paid=pay(order);no=ident(order['orderNo']);line=order['lines'][0]['lineId'];unit=order['lines'][0]['unitFen'];assert re.fullmatch('[0-9a-f]{32}',line)
 assert order['lines'][0]['boxes']==2
 sql("SET @fixture_now=TIMESTAMP('"+fixture_clock+"'); UPDATE cocoflash_purchase_order SET created_at=DATE_SUB(@fixture_now,INTERVAL 5 MINUTE),payment_deadline=DATE_ADD(@fixture_now,INTERVAL 11 MINUTE) WHERE order_no='"+no+"'; UPDATE cocoflash_mock_sale SET locked_at=DATE_SUB(@fixture_now,INTERVAL 4 MINUTE) WHERE order_no='"+no+"'; UPDATE cocoflash_mock_wechat_trade SET created_at=DATE_SUB(@fixture_now,INTERVAL 210 SECOND),paid_at=DATE_SUB(@fixture_now,INTERVAL 3 MINUTE) WHERE order_no='"+no+"'; UPDATE cocoflash_payment_receipt SET paid_at=DATE_SUB(@fixture_now,INTERVAL 3 MINUTE),observed_at=DATE_SUB(@fixture_now,INTERVAL 150 SECOND) WHERE order_no='"+no+"'; UPDATE cocoflash_mock_handoff SET accepted_at=DATE_SUB(@fixture_now,INTERVAL 61 SECOND) WHERE order_no='"+no+"' AND state='ACCEPTED'")
 assert sql("SELECT COUNT(*) FROM cocoflash_purchase_order o JOIN cocoflash_mock_sale s ON s.order_no=o.order_no JOIN cocoflash_mock_wechat_trade t ON t.order_no=o.order_no JOIN cocoflash_payment_receipt r ON r.order_no=o.order_no JOIN cocoflash_mock_handoff h ON h.order_no=o.order_no WHERE o.order_no='"+no+"' AND o.created_at<s.locked_at AND s.locked_at<t.created_at AND t.created_at<t.paid_at AND t.paid_at=r.paid_at AND r.paid_at<r.observed_at AND r.observed_at<h.accepted_at AND h.accepted_at<NOW(3)")=='1', 'restart fixture chronology invalid'
 case=post('after-sales/apply',{'orderNo':no,'requestKey':'desk-restart-'+uuid.uuid4().hex,'requestedRemedy':'REFUND_ONLY','reasonCode':'MISSING','details':'local synthetic','lines':[{'lineId':line,'boxes':1}]},member)
 aid=case['afterSaleNo'];assert re.fullmatch('[0-9a-f]{32}',aid)
 assert case['state']=='WAIT_STAFF' and sql("SELECT COUNT(*) FROM cocoflash_retail_auto_claim WHERE after_sale_no='"+aid+"'")=='0'
 staff='/admin-api/order/cocoflash/after-sales/'
 review={'orderNo':no,'afterSaleNo':aid,'decision':'REFUND_ONLY','reason':'verified short delivery','approvedFen':unit,'returnAddress':''}
 for unprivileged in (ops,finance):assert call(staff+'review','POST',review,unprivileged).get('code')!=0
 assert ok(call(staff+'review','POST',review,reviewer),'staff review')['state']=='READY_REFUND'
 assert post('after-sales/refresh',{'afterSaleNo':aid},member)['state']=='READY_REFUND'
 version=ok(call(staff+'detail?afterSaleNo='+aid,token=reviewer),'staff detail')['decision']['version']
 request={'orderNo':no,'afterSaleNo':aid,'approvedFen':unit,'decisionVersion':version}
 for unprivileged in (ops,finance):assert call(staff+'refund','POST',request,unprivileged).get('code')!=0
 marker('AFTER_REFUND_COMMIT');r=ok(call(staff+'refund','POST',request,reviewer),'staff refund');assert r['state']=='REFUND_PENDING' and r['refund']['state']=='SUCCESS';refund=case['refundNo'];assert re.fullmatch('[0-9a-f]{32}',refund)
 assert sql("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE refund_no='"+refund+"'")=='1'
 marker_file.write_text(json.dumps({'case':aid,'order':no,'refund':refund}));print('Merchant committed once, mall confirmation remains pending')
elif sys.argv[1]=='after':
 d=json.loads(marker_file.read_text());no=ident(d['order']);aid=d['case'];refund=d['refund'];assert re.fullmatch('[0-9a-f]{32}',aid) and re.fullmatch('[0-9a-f]{32}',refund)
 # No member API is used until the timer has observed and confirmed the original refund.
 until(lambda:sql("SELECT state FROM cocoflash_after_sale WHERE after_sale_no='"+aid+"'")=='REFUNDED',seconds=120)
 assert sql("SELECT (SELECT COUNT(*) FROM cocoflash_mock_sale WHERE order_no='"+no+"'),(SELECT COUNT(*) FROM cocoflash_mock_wechat_trade WHERE order_no='"+no+"'),(SELECT COUNT(*) FROM cocoflash_mock_refund WHERE refund_no='"+refund+"')")=='1\t1\t1'
 member=login_member('retail')
 for _ in range(2):assert post('after-sales/refresh',{'afterSaleNo':aid},member)['state']=='REFUNDED'
 assert sql("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE refund_no='"+refund+"'")=='1'
 print('After real restart, the timer confirmed the same original refund exactly once')
else:raise SystemExit('Expected before or after')
