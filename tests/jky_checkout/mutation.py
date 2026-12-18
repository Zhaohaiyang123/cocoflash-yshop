#!/usr/bin/env python3
"""Plant one qualification defect outside the checkout and require its diagnostic."""
from pathlib import Path
import os, subprocess, tempfile, sys
root=Path(__file__).resolve().parents[2]
src=root/'yshop-drink-boot3/yshop-module-mall/yshop-module-order-biz/src/main/java/co/yixiang/yshop/module/order/service/cocoflash/JackyunPurchaseAuthorizer.java'
original=src.read_text()
mode=sys.argv[1] if len(sys.argv)>1 else 'qualification'
if mode=='qualification':
    broken=original.replace('&& eligible(c,snapshot)', '&& true')
    expected='changed qualification expected false got true'
elif mode=='status':
    broken=original.replace('(status=0) AS enabled', 'status AS enabled')
    expected='create committed purchase expected true got false'
elif mode=='refund':
    broken=original.replace('&& rows(c,"SELECT refund_no FROM cocoflash_mock_refund WHERE order_no=? FOR UPDATE",sale.source()).isEmpty()', '&& true')
    expected='refunded payment cannot approve expected false got true'
else: raise SystemExit('unknown mutation')
if broken==original: raise SystemExit('mutation target missing')
repo=Path.home()/'.m2/repository'
jars=[repo/f'com/fasterxml/jackson/core/{n}/2.15.3/{n}-2.15.3.jar' for n in ('jackson-annotations','jackson-core','jackson-databind')]
classes=list((root/'yshop-drink-boot3').glob('**/target/classes'))
with tempfile.TemporaryDirectory() as td:
    source=Path(td)/'JackyunPurchaseAuthorizer.java'; source.write_text(broken)
    cp=os.pathsep.join(map(str,classes+jars))
    subprocess.run(['javac','-cp',cp,'-d',td,str(source)],cwd=root,check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
    result=subprocess.run(['python3','tests/jky_checkout/run.py'],cwd=root,env=dict(os.environ,JKY_TEST_OVERRIDE=td),capture_output=True,text=True)
    if result.returncode==0 or expected not in result.stderr:
        raise SystemExit(mode+' mutation was not detected at the expected assertion')
    print(mode+' mutation caught: '+expected)
