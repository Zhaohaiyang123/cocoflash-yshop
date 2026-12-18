import test from 'node:test'
import assert from 'node:assert/strict'
import { MISSING, valueOf, valuesFor, possible, initialChoices, selectedSku, matchesFilters, availability, money, localApiOrigin, scopedToken, catalogImageUrl, catalogRouteAllowed, localRequestAllowed, registrationTextUrl, validRegistrationText, registrationMaterialUrl, registrationMaterialType } from '../components/cocoflash/catalog-logic.mjs'
const product = { dimensions: [{key:'diameter'}, {key:'color'}, {key:'power'}, {key:'period'}], skus: [
  {id:1, values:{diameter:'14.2',color:'brown',power:'0',period:'daily'}, priceFen:8800, availableBoxes:12, buyable:true},
  {id:2, values:{diameter:'14.5',color:'gray',power:'0',period:'daily'}, priceFen:9200, availableBoxes:null, buyable:false},
  {id:3, values:{diameter:'14.2',color:'brown',period:'daily'}, priceFen:null, availableBoxes:0, buyable:false},
] }
test('only real combinations and fixed values', () => {
 assert.deepEqual(initialChoices(product), {period:'daily'})
 assert.equal(possible(product,{diameter:'14.2'},'color','gray'), false)
 assert.equal(possible(product,{diameter:'14.2'},'color','brown'), true)
 assert.equal(selectedSku(product,{diameter:'14.2',color:'gray',power:'0',period:'daily'}), null)
 assert.equal(selectedSku(product,{diameter:'14.2',color:'brown',power:'0',period:'daily'}).id,1)
 assert.equal(valueOf(product.skus[2],'power'),MISSING)
 assert.ok(valuesFor(product,'power').includes(MISSING))
})
test('filters combine dimensions on the same sku, values within a dimension OR', () => {
 assert.equal(matchesFilters(product,{diameter:['14.2'],color:['gray']}),false)
 assert.equal(matchesFilters(product,{diameter:['14.2'],color:['gray','brown']}),true)
 assert.equal(matchesFilters({skus:[{values:{color:'gray'}}]},{power:['0']}),false)
})
test('stock, price and role-visible amount', () => {
 assert.equal(availability(product.skus[0]),'')
 assert.equal(availability(product.skus[1]),'库存待查')
 assert.equal(availability(product.skus[2]),'缺货')
 assert.equal(availability({availableBoxes:2,priceFen:null,buyable:false}),'价格待确认')
 assert.equal(money(5),'¥0.05'); assert.equal(money(null),'价格待确认')
})

test('catalog tokens stay on their explicitly named local origin', () => {
 assert.equal(localApiOrigin('http://127.0.0.1:48582/app-api'), 'http://127.0.0.1:48582')
 assert.equal(localApiOrigin('https://example.com/app-api'), '')
 assert.equal(localApiOrigin('http://127.0.0.1.evil.test/app-api'), '')
 assert.equal(scopedToken('http://127.0.0.1:48582/app-api','http://127.0.0.1:48081','secret'), '')
 assert.equal(scopedToken('http://127.0.0.1:48582/app-api','http://127.0.0.1:48582','local'), 'local')
})

test('product images stay on the selected local API origin', () => {
 const base = 'http://127.0.0.1:48582/app-api'
 assert.equal(catalogImageUrl(base, '/app-api/product/cocoflash/image/a.jpg'), 'http://127.0.0.1:48582/app-api/product/cocoflash/image/a.jpg')
 assert.equal(catalogImageUrl(base, '//elsewhere.invalid/image.jpg'), '')
 assert.equal(catalogImageUrl(base, 'http://elsewhere.invalid/image.jpg'), '')
})

test('catalog mode permits registered catalog and order navigation', () => {
 assert.equal(catalogRouteAllowed('/pages/menu/menu'), true)
 assert.equal(catalogRouteAllowed('/pages/index/index?from=menu'), false)
 assert.equal(catalogRouteAllowed('/pages-user/login/login'), false)
 assert.equal(catalogRouteAllowed('/pages/order/order'), true)
 assert.equal(catalogRouteAllowed('/pages-cocoflash/order-detail'), true)
 assert.equal(catalogRouteAllowed('/pages-checkout/pay/pay'), false)
})

test('catalog mode blocks nonlocal network sinks', () => {
 const base = 'http://127.0.0.1:48132/app-api'
 assert.equal(localRequestAllowed(base, 'http://127.0.0.1:48132/app-api/product/cocoflash/catalog'), true)
 assert.equal(localRequestAllowed(base, 'https://elsewhere.invalid/app-api/member/auth/auth-session'), false)
 assert.equal(localRequestAllowed(base, 'http://127.0.0.1:48132.evil.invalid/path'), false)
 assert.equal(localRequestAllowed('', 'http://127.0.0.1:48132/path'), false)
})

test('registration material is restricted to the selected local origin and supported sample', () => {
 const base = 'http://127.0.0.1:48132/app-api'
 const path = '/app-api/product/cocoflash/demo-document'
 assert.equal(registrationTextUrl(base, {required:true, number:'TEST-LOCAL-A', documentUrl:path}), 'http://127.0.0.1:48132' + path + '.txt')
 assert.equal(registrationTextUrl(base, null), '')
 assert.equal(registrationTextUrl(base, {required:true}), '')
 assert.equal(registrationTextUrl(base, {documentUrl:'http://127.0.0.1:48582' + path}), '')
 assert.equal(registrationTextUrl(base, {documentUrl:'//other.invalid' + path}), '')
 assert.equal(registrationTextUrl(base, {documentUrl:path + '?redirect=other'}), '')
 assert.equal(registrationTextUrl('https://other.invalid/app-api', {documentUrl:path}), '')
})
test('registration material rejects failures, HTML, and empty responses', () => {
 assert.equal(validRegistrationText({statusCode:200, header:{'content-type':'text/plain; charset=utf-8'}, data:'合成本地演示资料'}), true)
 assert.equal(validRegistrationText({statusCode:200, header:{'content-type':'text/html'}, data:'<script>bad</script>'}), false)
 assert.equal(validRegistrationText({statusCode:404, header:{'content-type':'text/plain'}, data:'missing'}), false)
 assert.equal(validRegistrationText({statusCode:200, header:{'content-type':'text/plain'}, data:'  '}), false)
})

test('uploaded public assets allow only canonical local material IDs', () => {
 const base = 'http://127.0.0.1:48582/app-api'
 const path = '/app-api/product/cocoflash/material/' + 'a'.repeat(32)
 assert.equal(registrationMaterialUrl(base, {documentUrl:path}), 'http://127.0.0.1:48582' + path)
 assert.equal(catalogImageUrl(base, path), 'http://127.0.0.1:48582' + path)
 for (const invalid of [path+'?x=1', path+'/extra', path.toUpperCase(), '//outside.invalid'+path, '/app-api/infra/file/get/private', 'http://127.0.0.1:48583'+path]) {
  assert.equal(registrationMaterialUrl(base, {documentUrl:invalid}), '')
  assert.equal(catalogImageUrl(base, invalid), '')
 }
 assert.equal(registrationMaterialType({statusCode:200,tempFilePath:'local',header:{'content-type':'application/pdf'}}),'application/pdf')
 assert.equal(registrationMaterialType({statusCode:200,tempFilePath:'local',header:{'Content-Type':'image/png'}}),'image/png')
 assert.equal(registrationMaterialType({statusCode:200,tempFilePath:'local',header:{'content-type':'text/html'}}),'')
 assert.equal(registrationMaterialType({statusCode:404,tempFilePath:'local',header:{'content-type':'image/png'}}),'')
})

test('category facets use configured source keys, ordered categories and real same-SKU tuples', async () => {
 const { orderedCategories, configuredFacets } = await import('../components/cocoflash/catalog-logic.mjs')
 const a = { category:'日抛', dimensions:[
  {key:'lens',name:'镜片直径',unit:'mm'}, {key:'colorDiameter',name:'着色直径',unit:'mm'},
  {key:'color',name:'花色',unit:''}, {key:'pack',name:'每盒片数',unit:'片'}],
  skus:[{id:1,values:{lens:'14.2',colorDiameter:'13.0',color:'棕',pack:'10'}},
        {id:2,values:{lens:'14.5',colorDiameter:'13.5',color:'灰',pack:'30'}}] }
 const b = { category:'护理', dimensions:[{key:'pack',name:'包装',unit:''}],skus:[{id:3,values:{pack:'单盒'}}] }
 const config=[{name:'护理',filters:['pack']},{name:'日抛',filters:['lens','colorDiameter','color']}]
 assert.deepEqual(orderedCategories([a,b],config), ['护理','日抛'])
 const facets=configuredFacets([a],config,'日抛')
 assert.deepEqual(facets.map(x=>x.key),['lens','colorDiameter','color'])
 assert.deepEqual(facets[0].values,['14.2','14.5'])
 assert.deepEqual(facets[1].values,['13.0','13.5'])
 assert.equal(matchesFilters(a,{lens:['14.2'],color:['灰']}),false)
 assert.equal(matchesFilters(a,{lens:['14.2'],color:['棕','灰']}),true)
 assert.deepEqual(configuredFacets([b],config,'护理').map(x=>x.key),['pack'])
 assert.equal(configuredFacets([a],[], '日抛').length,4)
})


test('a facet configured for one category cannot match another category by accident', async () => {
 const { matchesConfiguredFilters } = await import('../components/cocoflash/catalog-logic.mjs')
 const products = [
   { category:'镜片', skus:[{values:{diameter:'14.2',color:'棕'}}] },
   { category:'护理', skus:[{values:{diameter:'14.2',color:'蓝'}}] }
 ]
 const settings=[{name:'镜片',filters:['diameter','color']},{name:'护理',filters:[]}]
 assert.equal(matchesConfiguredFilters(products[0],{diameter:['14.2']},settings),true)
 assert.equal(matchesConfiguredFilters(products[1],{diameter:['14.2']},settings),false)
 assert.equal(matchesConfiguredFilters(products[1],{},settings),true)
})

test('a category named 全部 keeps its own ID and never selects all products', async () => {
 const { categoryTabs, belongsToCategory, ALL_CATEGORIES } = await import('../components/cocoflash/catalog-logic.mjs')
 const products = [
  {id:1, categoryId:12, category:'全部', skus:[]},
  {id:2, categoryId:13, category:'日抛', skus:[]},
  {id:3, categoryId:null, category:'旧分类', skus:[]}
 ]
 const settings = [{id:12,name:'全部',filters:[]},{id:13,name:'日抛',filters:[]}]
 const tabs=categoryTabs(products,settings)
 assert.deepEqual(tabs.map(x=>x.label), ['全部商品','全部','日抛','旧分类'])
 assert.equal(tabs[0].key, ALL_CATEGORIES)
 assert.equal(tabs[1].key, 'id:12')
 assert.deepEqual(products.filter(p=>belongsToCategory(p,tabs[0])).map(p=>p.id),[1,2,3])
 assert.deepEqual(products.filter(p=>belongsToCategory(p,tabs[1])).map(p=>p.id),[1])
 assert.deepEqual(products.filter(p=>belongsToCategory(p,tabs[2])).map(p=>p.id),[2])
 assert.deepEqual(products.filter(p=>belongsToCategory(p,tabs[3])).map(p=>p.id),[3])
 assert.equal(belongsToCategory({categoryId:99,category:'全部'},tabs[1]),false)
})


test('category settings failure preserves actual category IDs and legacy rows', async () => {
 const { categoryTabs, belongsToCategory } = await import('../components/cocoflash/catalog-logic.mjs')
 const products = [
  {id:1,categoryId:12,category:'日抛'}, {id:2,categoryId:13,category:'全部'},
  {id:3,categoryId:null,category:'旧分类'}, {id:4,categoryId:14,category:'日抛'}
 ]
 const fallback=categoryTabs(products,[])
 assert.deepEqual(fallback.map(t=>t.key),['all','id:12','id:13','legacy:旧分类','id:14'])
 assert.deepEqual(fallback.map(t=>products.filter(p=>belongsToCategory(p,t)).map(p=>p.id)),[[1,2,3,4],[1],[2],[3],[4]])
 const recovered=categoryTabs(products,[{id:12,name:'日抛',filters:[]},{id:13,name:'全部',filters:[]},{id:14,name:'日抛',filters:[]}])
 assert.deepEqual(products.filter(p=>belongsToCategory(p,recovered.find(t=>t.key===fallback[1].key))).map(p=>p.id),[1])
})


test('store credentials accept mixed-case document headers and require a downloaded file', () => {
  const reply = {statusCode:200, header:{'CONTENT-type':'image/jpeg; charset=binary'}}
  assert.equal(registrationMaterialType(reply),'')
  assert.equal(registrationMaterialType({...reply,tempFilePath:'local'}),'image/jpeg')
})


test('customer specification labels never expose internal keys', async () => {
  const { dimensionName } = await import('../components/cocoflash/catalog-logic.mjs')
  assert.equal(dimensionName({key:'specification',name:'specification'}), '规格')
  assert.equal(dimensionName({key:'other',name:'internal_code'}), '规格')
  assert.equal(dimensionName({key:'power',name:'镜片度数'}), '镜片度数')
})
