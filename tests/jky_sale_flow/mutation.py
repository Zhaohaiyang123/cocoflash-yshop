#!/usr/bin/env python3
"""Require individual SQL scenarios to catch deliberately broken correction guards."""
from pathlib import Path
import os, subprocess, sys, tempfile
root=Path(__file__).resolve().parents[2]
base=root/'yshop-drink-boot3/yshop-module-mall/yshop-module-order-biz/src/main/java/co/yixiang/yshop/module/order/service/cocoflash'
mode=sys.argv[1]
if mode=='terminal':
    source=base/'JackyunSaleFlow.java'
    old='&& authorizer.authorize(c,JackyunOrderLedger.Purpose.PROJECT_RELEASE,sale,actor)'
    new='&& true'
    case='receipt-in-flight'
elif mode=='refund-id':
    source=base/'JackyunPurchaseAuthorizer.java'
    old='eq(UUID.nameUUIDFromBytes(("CANCEL_FULL:"+sale.source()).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString().replace("-",""),refund.get("refund_no"))'
    new='refund.get("refund_no") instanceof String id && id.matches("[0-9a-f]{32}")'
    case='wrong-refund-id'
elif mode=='partial':
    source=base/'JackyunPurchaseAuthorizer.java'
    old='if (projection && Set.of("RELEASE_PENDING","SHORTAGE").contains(state) && !yes(o.get("cancel_requested"))) {'
    new='if (false) {'
    case='partial-contradiction'
elif mode=='abandoned':
    source=base/'JackyunSaleFlow.java'
    old='&& authorizer.authorize(c,JackyunOrderLedger.Purpose.PROJECT_ABANDONED,sale,actor)'
    new='&& true'
    case='abandoned-command'
else: raise SystemExit('unknown defect')
original=source.read_text(); broken=original.replace(old,new)
if broken==original: raise SystemExit('mutation target missing')
repo=Path.home()/'.m2/repository'
jars=[repo/f'com/fasterxml/jackson/core/{n}/2.15.3/{n}-2.15.3.jar' for n in ('jackson-annotations','jackson-core','jackson-databind')]
jars += [repo/f'org/springframework/spring-{n}/6.1.3/spring-{n}-6.1.3.jar' for n in ('core','jcl','beans','jdbc','tx')]
classes=list((root/'yshop-drink-boot3').glob('**/target/classes'))
with tempfile.TemporaryDirectory() as td:
    mutant=Path(td)/source.name; mutant.write_text(broken)
    subprocess.run(['javac','-cp',os.pathsep.join(map(str,classes+jars)),'-d',td,str(mutant)],cwd=root,check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
    result=subprocess.run(['python3','tests/jky_checkout/run.py','audit',case],cwd=root,env=dict(os.environ,JKY_TEST_OVERRIDE=td),capture_output=True,text=True)
    if result.returncode==0 or 'COUNTEREXAMPLE '+case not in result.stdout: raise SystemExit(mode+' defect not caught by '+case)
    print(mode+' defect caught by '+case)
