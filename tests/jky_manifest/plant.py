#!/usr/bin/env python3
"""Plant named defects temporarily and require a test assertion to detect each."""
import os
from pathlib import Path
import subprocess
import sys
root = Path(__file__).resolve().parents[2]
base = root / 'yshop-drink-boot3/yshop-module-mall/yshop-module-product-biz/src/main/java/co/yixiang/yshop/module/product/service/cocoflash'
source = base / 'JackyunStoreCatalogSource.java'
gateway = base / 'jackyun/JackyunGateway.java'
helper = base / 'jackyun/JackyunPageEvidence.java'
plants = [
    ('warehouse identity', source, '!WAREHOUSE_ID.equals(id(w,"warehouseId"))', 'false'),
    ('goods count conservation', source, 'page.total() > expected.size()-seen.size()', 'false'),
    ('SKU barcode', source, '!a.barcode().equals(text(row,"skuBarcode"))', 'false'),
    ('page offset', helper, 'number(offset, false) != expectedOffset', 'false'),
    ('buyer identity', gateway, '!nonblank(order.path(field))', 'false'),
    ('amount conservation', gateway, 'Math.addExact(total, freight) != payment', 'false'),
]
original = {p: p.read_text() for p in (source, gateway, helper)}
if not os.environ.get('JAVA_HOME') or not os.environ.get('CATALOG_MAVEN'):
    sys.exit('JAVA_HOME and CATALOG_MAVEN are required')
try:
    for name, path, needle, replacement in plants:
        if original[path].count(needle) != 1: sys.exit('Plant anchor missing or ambiguous: ' + name)
        path.write_text(original[path].replace(needle, replacement, 1))
        result = subprocess.run(['sh', str(root / 'tests/jky_manifest/run.sh')], cwd=root, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        path.write_text(original[path])
        if result.returncode == 0 or 'Failures:' not in result.stdout or 'Errors: 0' not in result.stdout:
            sys.exit('Plant did not cause a test assertion failure: ' + name + '\n' + result.stdout[-3000:])
        print('Caught planted defect: ' + name, flush=True)
finally:
    for path, text in original.items(): path.write_text(text)
