from pathlib import Path
base=Path('yshop-drink-boot3/yshop-module-mall/yshop-module-order-biz/src/main/java/co/yixiang/yshop/module/order/service/cocoflash')
ledger=(base/'jackyun/JackyunOrderLedger.java').read_text()
service=(base/'jackyun/JackyunTradeService.java').read_text()
flow=(base/'JackyunSaleFlow.java').read_text()
def check(l,s,f):
    start=l.index('void fenceAbsentCancellation(')
    finish=l.index('private static boolean ownsPreflight(',start)
    barrier=l[start:finish]
    assert 'FOR UPDATE' in barrier and "'ABSENCE_PENDING'" in barrier
    assert 'CANCEL_EVIDENCE_CONFLICT' in barrier and 'Purpose.PROJECT_ABANDONED' in barrier
    recover=s[s.index('public boolean recoverAbsentCancellation('):s.index('public Response act(')]
    assert recover.index('fenceAbsentCancellation') < recover.index('findAbsent') < recover.index('finishAbsentCancellation')
    assert 'service(tenant,member).createClaimed(order,isolationMarker)' in f
    assert 'svc.confirmWarehouse(owner)' in f and 'State.SUBMITTED' in f
check(ledger,service,flow)
try: check(ledger,service.replace('ledger.fenceAbsentCancellation(order,authorizer,actorId);',''),flow)
except (AssertionError,ValueError): print('PASS barrier ordering and planted missing fence')
else: raise AssertionError('Missing fence was not detected')
def busy(f):
    start=f.index('private boolean closeUnsentBusy(')
    end=f.index('private void recoverPaidGuards(',start)
    scope=f[start:end]
    for needle in ('send_started=0','cancel_requested=0','payment_deadline IS NULL','cocoflash_jky_sale_command','cocoflash_jky_sale_sku_guard','cocoflash_jky_wms_receipt','cocoflash_mock_wechat_trade','cocoflash_payment_receipt'):
        assert needle in scope,needle
    assert "s.phase='SUBMITTED'" in f and 'svc.confirmWarehouse(owner); continue' in f
busy(flow)
try: busy(flow.replace('send_started=0','send_started=1'))
except AssertionError: print('PASS busy check catches planted send marker')
else: raise AssertionError('unsafe busy close survived')
