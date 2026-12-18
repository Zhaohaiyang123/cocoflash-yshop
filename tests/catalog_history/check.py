from pathlib import Path
root=Path(__file__).resolve().parents[2]/'yshop-drink-boot3/yshop-module-mall/yshop-module-product-biz/src/main/java/co/yixiang/yshop/module/product'
m=(root/'dal/mysql/cocoflash/ProductMaterialMapper.java').read_text()
s=(root/'service/cocoflash/ProductMaterialService.java').read_text()
c=(root/'controller/admin/cocoflash/CatalogAdminController.java').read_text()
def check(mapper):
    query=mapper.split('List<Map<String,Object>> historyPage')[0].rsplit('@Select(',1)[-1]
    assert 'tenant_id=#{tenant}' in query and 'product_id=#{product}' in query
    assert 'ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}' in query
    assert 'id <= #{anchor}' in query
check(m)
for old in [' LIMIT #{limit} OFFSET #{offset}', 'tenant_id=#{tenant} AND ', ' AND id <= #{anchor}']:
    try:
        pos=m.index('List<Map<String,Object>> historyPage')
        before=m[:pos]; start=before.rfind('@Select(')
        check(before[:start]+before[start:].replace(old,'',1)+m[pos:])
    except AssertionError: pass
    else: raise AssertionError('planted pagination or isolation defect escaped')
assert 'pageNo < 1 || pageSize < 1 || pageSize > 50' in s
assert "@ss.hasPermission('shop:store-product:query')" in c.split('@GetMapping("/history-page")')[1].split('public CommonResult',1)[0]
print('History query shape and two planted defects passed. Runtime behavior not covered.')
