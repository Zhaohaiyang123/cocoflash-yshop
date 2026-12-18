#!/usr/bin/env python3
"""Run after Maven compile, with JKY_TEST_* set to a disposable MySQL schema."""
from pathlib import Path
import os, subprocess, tempfile, sys
root=Path(__file__).resolve().parents[2]
repo=Path.home()/'.m2/repository'
classes=[str(p) for p in (root/'yshop-drink-boot3').glob('**/target/classes')]
jars=[repo/f'com/fasterxml/jackson/core/{name}/2.15.3/{name}-2.15.3.jar' for name in ('jackson-annotations','jackson-core','jackson-databind')]
jars += [repo/f'org/springframework/spring-{name}/6.1.3/spring-{name}-6.1.3.jar' for name in ('core','jcl','beans','jdbc','tx','context','aop','expression')]
jars += [repo/'com/mysql/mysql-connector-j/8.3.0/mysql-connector-j-8.3.0.jar']
jars += [repo/f'org/springframework/boot/{name}/3.2.2/{name}-3.2.2.jar' for name in ('spring-boot','spring-boot-autoconfigure')]
jars += [repo/'org/slf4j/slf4j-api/2.0.11/slf4j-api-2.0.11.jar']
if not all(x.exists() for x in jars): raise SystemExit('Required Jackson 2.15.3 and MySQL 8.3.0 jars missing')
if not all(os.environ.get('JKY_TEST_'+x) for x in ('URL','USER','PASSWORD')): raise SystemExit('Disposable MySQL credentials required')
with tempfile.TemporaryDirectory() as build:
    cp=os.pathsep.join(([os.environ['JKY_TEST_OVERRIDE']] if os.environ.get('JKY_TEST_OVERRIDE') else [])+classes+[str(p) for p in jars])
    tests=[str(p) for p in sorted((root/'tests/jky_checkout').glob('*.java'))]+[str(p) for p in sorted((root/'tests/jky_ledger').glob('*.java'))]+[str(p) for p in sorted((root/'tests/jky_sale_flow').glob('*.java'))]
    subprocess.run(['javac','-cp',cp,'-d',build,*tests],cwd=root,check=True)
    mode=sys.argv[1] if len(sys.argv)>1 else 'builder'
    names={'builder':['co.yixiang.yshop.module.order.service.cocoflash.JackyunCheckoutOrderTest','co.yixiang.yshop.module.order.service.cocoflash.JackyunPurchaseAuthorizerTest','co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunPurchaseLedgerTest','co.yixiang.yshop.module.order.service.cocoflash.jackyun.HistoricalWarehouseFixtureTest'],
           'historical-warehouse':['co.yixiang.yshop.module.order.service.cocoflash.jackyun.HistoricalWarehouseFixtureTest'],
           'decision':['co.yixiang.yshop.module.order.service.cocoflash.DecisionAudit'],
           'wire':['co.yixiang.yshop.module.order.service.cocoflash.jackyun.DecisionWireAudit'],
           'flow':['co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleFlowTest'],
           'audit':['co.yixiang.yshop.module.order.service.cocoflash.jackyun.FlowAudit'],
           'application':['co.yixiang.yshop.module.order.service.cocoflash.jackyun.ApplicationAudit'],
           'beans':['co.yixiang.yshop.module.order.service.cocoflash.jackyun.BeanAudit'],
           'correction':['co.yixiang.yshop.module.order.service.cocoflash.jackyun.CorrectionAudit'],
           'interrupted':['co.yixiang.yshop.module.order.service.cocoflash.jackyun.InterruptedRecoveryAudit'],
           'hard-stop':['co.yixiang.yshop.module.order.service.cocoflash.jackyun.HardStopRecoveryAudit'],
           'payment-restart':['co.yixiang.yshop.module.order.service.cocoflash.jackyun.PaymentProjectionRestart'],
           'witness-boundary':['co.yixiang.yshop.module.order.service.cocoflash.jackyun.WitnessBoundary']}
    if mode not in names: raise SystemExit('unknown test mode')
    if mode=='builder' and len(names[mode])!=4: raise SystemExit('builder requires all 4 companion programs')
    for test in names[mode]:
        subprocess.run(['java','-cp',cp+os.pathsep+build,test,str(root),*sys.argv[2:]],cwd=root,check=True)
