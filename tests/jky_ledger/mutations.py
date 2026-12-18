#!/usr/bin/env python3
"""Run isolated source mutants against the disposable MySQL schema from db_test.py."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

root = Path(__file__).resolve().parents[2]
java = Path('yshop-drink-boot3/yshop-module-mall/yshop-module-order-biz/src/main/java/co/yixiang/yshop/module/order/service/cocoflash/jackyun')
mutants = {
    'wms-contradictory-count': ('JackyunSaleClient.java', '!(stockPointZero && total.intValue() == 0)', '!(total.intValue() == 0)'),
    'offset-without-index': ('JackyunSaleClient.java', '!index.isIntegralNumber() || !offset.isIntegralNumber()', '!offset.isIntegralNumber()'),
    'sku-owner': ('JackyunOrderLedger.java', '!order.source().equals(r.getString(1))', 'false'),
    'claim-authorization': ('JackyunOrderLedger.java', '!authorizer.authorize(c,Purpose.valueOf(action.name()),order,actorId)', 'false'),
    'cancel-requires-release': ('JackyunOrderLedger.java', 'case "CANCEL" -> observation.state()==JackyunSaleClient.State.RELEASED;', 'case "CANCEL" -> observation.state()==JackyunSaleClient.State.HELD;'),
    'recovery-authorization': ('JackyunOrderLedger.java', '!authorizer.authorize(c,Purpose.RECOVER_INTERRUPTED,s.order(),actorId)', 'false'),
    'warehouse-guard-release': ('JackyunOrderLedger.java', 'update(c,"DELETE FROM cocoflash_jky_sale_sku_guard WHERE owner_source=?",sourceNo);\n            return null;\n        });\n    }\n\n}', 'return null;\n        });\n    }\n\n}'),
}
for name, (file, old, new) in mutants.items():
    with tempfile.TemporaryDirectory() as temp:
        dest = Path(temp)
        (dest / java).mkdir(parents=True)
        for source in (root / java).glob('*.java'):
            shutil.copy(source, dest / java / source.name)
        target = dest / java / file
        original = target.read_text()
        if original.count(old) != 1:
            raise SystemExit(f'{name}: mutation anchor is not unique')
        target.write_text(original.replace(old, new))
        shutil.copytree(root / 'tests/jky_ledger', dest / 'tests/jky_ledger')
        (dest / 'yshop-drink-boot3/sql/cocoflash').mkdir(parents=True)
        shutil.copy(root / 'yshop-drink-boot3/sql/cocoflash/022_jackyun_sale_ledger.sql', dest / 'yshop-drink-boot3/sql/cocoflash/')
        result = subprocess.run(['sh', 'tests/jky_ledger/run.sh'], cwd=dest, env=os.environ, capture_output=True, text=True)
        if result.returncode == 0 or 'AssertionError' not in result.stderr:
            raise SystemExit(f'{name}: not caught by assertion\n{result.stdout}\n{result.stderr}')
        print(f'{name}: caught: ' + next(x.strip() for x in result.stderr.splitlines() if 'AssertionError' in x))
