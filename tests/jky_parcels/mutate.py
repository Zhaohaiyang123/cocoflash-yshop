#!/usr/bin/env python3
"""Plant one defect at a time in this isolated worktree, run fixtures, and restore."""
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
source = root / 'yshop-drink-boot3/yshop-module-mall/yshop-module-order-biz/src/main/java/co/yixiang/yshop/module/order/service/cocoflash/jackyun/JackyunParcelNormalizer.java'
original = source.read_text()
plants = [
    ('pending completion', 'jobs.stream().allMatch(job -> exactInt(job.path("orderStatus"), 7))', 'true', 'pending cannot prove full shipment without placeholder'),
    ('typed variety', '!a.path("breedCount").isMissingNode() && !a.path("breedCount").isNull() && !nonnegativeInt(a.path("breedCount"))', '!empty(a.path("breedCount")) && !nonnegativeInt(a.path("breedCount"))', 'typed variety required'),
    ('package chronology', 'packCreate = suppliedTime(b, "gmtCreate", id)', 'packCreate = null', 'package creation chronology'),
    ('job chronology', 'jobSend = suppliedTime(job, "sendTime", id)', 'jobSend = null', 'job sender chronology'),
    ('actual quantity', 'actual.decimalValue().compareTo(packed) != 0', 'false', 'explicit zero conflicts'),
    ('variety', 'variety.intValue() != lines.stream().map(Line::sku).distinct().count()', 'false', 'variety count conflict'),
    ('nested goods', '!empty(a.path("goodsList"))', 'text(a, "goodsList") != null', 'structured goods'),
    ('omitted package', 'if (amount.longValue() != actual)', 'if (false && amount.longValue() != actual)', 'job count detects omitted parcel'),
    ('oversized page', '!exactInt(page.path("total"), data.size())', 'page.path("total").asInt() != data.size()', 'huge page total'),
    ('string quantity', 'if (!nonnegativeInt(quantity)) issue', 'if (quantity.isTextual()) { } else if (!nonnegativeInt(quantity)) issue', 'string OMS quantity'),
    ('privilege denial', '!empty(result.path("noPrivilegeItem"))', 'false', 'privilege denial'),
]
try:
    for name, before, after, expected in plants:
        if original.count(before) != 1:
            raise RuntimeError(f'plant anchor is not unique: {name}')
        mutated = original.replace(before, after, 1)
        if name == 'nested goods':
            guard = '!(a.path("goodsList").isNull() || a.path("goodsList").isTextual() && a.path("goodsList").asText().isBlank())'
            if mutated.count(guard) != 1:
                raise RuntimeError('nested goods guard not found')
            mutated = mutated.replace(guard, 'false', 1)
        source.write_text(mutated)
        run = subprocess.run([str(root / 'tests/jky_parcels/run.sh')], cwd=root, text=True, capture_output=True)
        output = run.stdout + run.stderr
        if run.returncode == 0 or expected not in output:
            raise RuntimeError(f'plant not caught by expected assertion: {name}: {output}')
        print(f'{name}: caught by {expected}')
finally:
    source.write_text(original)
