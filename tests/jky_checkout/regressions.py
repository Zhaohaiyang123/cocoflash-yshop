#!/usr/bin/env python3
"""Plant all seven independently reported decision defects in a temporary class."""
from pathlib import Path
import os, subprocess, tempfile, sys
root=Path(__file__).resolve().parents[2]
src=root/'yshop-drink-boot3/yshop-module-mall/yshop-module-order-biz/src/main/java/co/yixiang/yshop/module/order/service/cocoflash/JackyunPurchaseAuthorizer.java'
original=src.read_text(); broken=original
changes=[
 (' && !requestedAt.isAfter(paidAt)',''),
 ('\n                    && !time(receipts.get(0).get("observed_at")).isAfter(now)',''),
 ('if ("REFUND_PENDING".equals(state)) {','if ("REFUND_PENDING".equals(state) && trade!=null && "SUCCESS".equals(trade.get("state"))) {'),
 ('eq("CANCEL_FULL",refund.get("purpose")) && ',' '),
 (' && !completed.isBefore(paidAt)',''),
 (' && !completed.isAfter(now)','')]
for old,new in changes:
    if broken.count(old)!=1: raise SystemExit('mutation target not unique: '+old)
    broken=broken.replace(old,new)
repo=Path.home()/'.m2/repository'
jars=[repo/f'com/fasterxml/jackson/core/{n}/2.15.3/{n}-2.15.3.jar' for n in ('jackson-annotations','jackson-core','jackson-databind')]
classes=list((root/'yshop-drink-boot3').glob('**/target/classes'))
mode=sys.argv[1] if len(sys.argv)>1 else 'decision'
if mode not in ('decision','wire'): raise SystemExit('expected decision or wire')
with tempfile.TemporaryDirectory() as td:
    source=Path(td)/'JackyunPurchaseAuthorizer.java'; source.write_text(broken)
    subprocess.run(['javac','-cp',os.pathsep.join(map(str,classes+jars)),'-d',td,str(source)],cwd=root,check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
    result=subprocess.run(['python3','tests/jky_checkout/run.py',mode],cwd=root,env=dict(os.environ,JKY_TEST_OVERRIDE=td),capture_output=True,text=True)
    expected=['receipt observation in the future cannot audit','provider payment predating its own request cannot audit',
              'refund pending without merchant trade or receipt cannot release','refund pending contradicted by merely CLOSED cannot release',
              'refund belonging to unrelated purpose cannot release','refund completion before payment cannot release','refund completion in future cannot release']
    if mode=='wire': expected=['refund-pending trade and receipt absent, mock transport attempted CANCEL=true']
    missing=[label for label in expected if 'COUNTEREXAMPLE '+label not in result.stdout]
    if result.returncode==0 or missing: raise SystemExit('missing intended regression controls: '+repr(missing))
    print(f'{mode} mutation caught {len(expected)}/{len(expected)} intended defects')
