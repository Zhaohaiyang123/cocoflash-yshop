#!/usr/bin/env python3
"""Temporarily remove correction guards and require focused assertion failures."""
import os
from pathlib import Path
import subprocess
import sys
root = Path(__file__).resolve().parents[2]
base = root / 'yshop-drink-boot3/yshop-module-mall/yshop-module-product-biz/src/main/java/co/yixiang/yshop/module/product/service/cocoflash'
source = base / 'JackyunStoreCatalogSource.java'
helper = base / 'jackyun/JackyunPageEvidence.java'
plants = [
    ('missing primary specification number', source, 'text(row,"skuNo")', '(row.path("skuNo").isTextual() ? text(row,"skuNo") : text(row,"skuCode"))'),
    ('explicit error flag', helper, '&& bool(value)) throw new IOException(\"SOURCE_ERROR_REPORTED\");', '&& false) throw new IOException(\"SOURCE_ERROR_REPORTED\");'),
    ('unproven continuation', helper, 'for (String key : List.of("nextCursor", "nextPage", "nextPageToken", "scrollId", "cursor"))', 'if (false) for (String key : List.of("nextCursor", "nextPage", "nextPageToken", "scrollId", "cursor"))'),
]
original = {p: p.read_text() for p in (source, helper)}
if not os.environ.get('JAVA_HOME') or not os.environ.get('CATALOG_MAVEN'):
    sys.exit('JAVA_HOME and CATALOG_MAVEN are required')
try:
    for name, path, needle, replacement in plants:
        if len(sys.argv) > 1 and name not in sys.argv[1:]: continue
        if original[path].count(needle) != 1: sys.exit('Plant anchor missing or ambiguous: ' + name)
        path.write_text(original[path].replace(needle, replacement, 1))
        result = subprocess.run(['sh', str(root / 'tests/jky_manifest/run.sh')], cwd=root, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        path.write_text(original[path])
        if result.returncode == 0 or 'Failures:' not in result.stdout or 'Errors: 0' not in result.stdout:
            sys.exit('Plant did not cause a test assertion failure: ' + name + '\n' + result.stdout[-3000:])
        print('Caught planted defect: ' + name, flush=True)
finally:
    for path, text in original.items(): path.write_text(text)
