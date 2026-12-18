#!/usr/bin/env python3
"""Compile deliberately defective flow outside the checkout and demand the named assertion."""
from pathlib import Path
import os, subprocess, sys, tempfile
root=Path(__file__).resolve().parents[2]
src=root/'yshop-drink-boot3/yshop-module-mall/yshop-module-order-biz/src/main/java/co/yixiang/yshop/module/order/service/cocoflash/JackyunSaleFlow.java'
original=src.read_text()
mode=sys.argv[1]
if mode=='deadline':
    broken=original.replace('held.toLocalDateTime().plusMinutes(15)','held.toLocalDateTime().plusMinutes(16)')
    expected='deadline from durable first observation'
elif mode=='replay':
    broken=original.replace('if (existing!=null) { if (!order.equals(existing.order()))', 'if (existing!=null && "RECONCILE".equals(existing.phase())) return new Result("WAIT_PAY","REPLAYED");\n        if (existing!=null) { if (!order.equals(existing.order()))')
    expected='uncertain duplicate remains pending'
else: raise SystemExit('unknown defect')
if broken==original: raise SystemExit('mutation target missing')
repo=Path.home()/'.m2/repository'
jars=[repo/f'com/fasterxml/jackson/core/{n}/2.15.3/{n}-2.15.3.jar' for n in ('jackson-annotations','jackson-core','jackson-databind')]
jars += [repo/f'org/springframework/spring-{n}/6.1.3/spring-{n}-6.1.3.jar' for n in ('core','jcl','beans','jdbc','tx')]
classes=list((root/'yshop-drink-boot3').glob('**/target/classes'))
with tempfile.TemporaryDirectory() as td:
    source=Path(td)/'JackyunSaleFlow.java'; source.write_text(broken)
    subprocess.run(['javac','-cp',os.pathsep.join(map(str,classes+jars)),'-d',td,str(source)],cwd=root,check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
    result=subprocess.run(['python3','tests/jky_checkout/run.py','flow'],cwd=root,env=dict(os.environ,JKY_TEST_OVERRIDE=td),capture_output=True,text=True)
    if result.returncode==0 or expected not in result.stderr: raise SystemExit(mode+' defect not caught at expected assertion')
    print(mode+' defect caught: '+expected)
