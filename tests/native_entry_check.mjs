import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { catalogRouteAllowed, localRequestAllowed } from '../yshop-drink-uniapp-vue3/components/cocoflash/catalog-logic.mjs'
const root=new URL('../yshop-drink-uniapp-vue3/',import.meta.url)
const pages=JSON.parse(await readFile(new URL('pages.json',root),'utf8'))
const registered=new Set([...pages.pages.map(x=>'/'+x.path),...(pages.subPackages||[]).flatMap(pkg=>pkg.pages.map(x=>'/'+pkg.root+'/'+x.path))])
const expected=['/pages/menu/menu','/pages/order/order','/pages/mine/mine','/pages-cocoflash/order-detail','/pages-cocoflash/account','/pages-cocoflash/qualification','/pages-cocoflash/cart','/pages-cocoflash/checkout','/pages-user/address/address','/pages-user/address/add']
for(const path of expected){assert.ok(registered.has(path),`${path} is not registered`);assert.equal(catalogRouteAllowed(path),true,`${path} is blocked`);assert.equal(catalogRouteAllowed(path+'?from=test'),true,`${path} with query is blocked`)}
for(const path of ['/pages/index/index','/pages/index/index?from=menu','/pages-user/login/login','/pages-checkout/pay/pay','/pages-user/store/store','/pages-cocoflash/not-registered','https://example.invalid/pages/menu/menu'])assert.equal(catalogRouteAllowed(path),false,`${path} should remain blocked`)
assert.equal(localRequestAllowed('http://127.0.0.1:48590/app-api','https://example.invalid/app-api'),false)
const app=await readFile(new URL('App.vue',root),'utf8'), launch=app.slice(app.indexOf('onLaunch(() => {'),app.indexOf('\nonShow(() => {'))
assert.match(app,/import\s*\{\s*catalogRouteAllowed,\s*localRequestAllowed\s*\}\s*from\s*['"]@\/components\/cocoflash\/catalog-logic\.mjs['"]/)
const hooks={},toasts=[];let destination=''
const uni={addInterceptor:(method,hook)=>{hooks[method]=hook},showToast:x=>toasts.push(x),navigateTo:o=>{if(hooks.navigateTo.invoke(o)!==false)destination=o.url}}
new Function('onLaunch','main','catalogMode','catalogApiBase','uni','catalogRouteAllowed','localRequestAllowed',launch)(f=>f(),{init(){}},true,'http://127.0.0.1:48590/app-api',uni,catalogRouteAllowed,localRequestAllowed)
for(const method of ['navigateTo','redirectTo','reLaunch','switchTab']){assert.ok(hooks[method],`${method} interceptor missing`);for(const path of expected)assert.notEqual(hooks[method].invoke({url:path}),false,`${method} blocked ${path}`);assert.equal(hooks[method].invoke({url:'/pages-checkout/pay/pay'}),false)}
assert.notEqual(hooks.switchTab.invoke({url:'/'}),false,'H5 first tab must accept its root alias')
for (const method of ['navigateTo','redirectTo','reLaunch','switchTab']) {
  if (method !== 'switchTab') assert.equal(hooks[method].invoke({url:'/'}),false,`${method} accepted root`)
  for (const url of ['/?from=menu','//','/pages/index/index']) {
    assert.equal(hooks[method].invoke({url}),false,`${method} accepted ${url}`)
  }
}
console.log('RAW first page', pages.pages[0])
assert.equal(pages.pages[0].path,'pages/menu/menu','launch must open shopping directly')
assert.deepEqual(registered,new Set(expected))
const tabs=pages.tabBar.list
assert.deepEqual(tabs.map(x=>x.pagePath),['pages/menu/menu','pages/order/order','pages/mine/mine'])
assert.deepEqual(tabs.map(x=>x.text),['选购','订单','我的'])
for(const tab of tabs) assert.equal(catalogRouteAllowed('/'+tab.pagePath),true,`${tab.pagePath} must be accessible`)
const mine=await readFile(new URL('pages/mine/mine.vue',root),'utf8')
assert.match(mine,/<Account ref="account"/)
for (const path of [...expected.map(route => route.slice(1) + '.vue'), 'utils/router.js', 'components/cocoflash/Catalog.vue']) {
  const source = await readFile(new URL(path,root),'utf8')
  assert.doesNotMatch(source,/pages\/index\/index|首页/,`${path} has a retired home link`)
}
for (const path of ['utils/router.js','pages-cocoflash/account.vue']) {
  assert.match(await readFile(new URL(path,root),'utf8'),/uni\.switchTab\(\{\s*url:\s*'\/pages\/menu\/menu'/,`${path} must return to shopping`)
}
const menu=await readFile(new URL('pages/menu/menu.vue',root),'utf8')
assert.match(menu,/<Catalog ref="catalog"/)
const catalog=await readFile(new URL('components/cocoflash/Catalog.vue',root),'utf8')
assert.match(catalog,/<view class="shop" :class="\{ 'shop-hidden': loading \|\| !!error \}">\s*<scroll-view/,'catalog scroll views must remain mounted during refresh')
assert.match(catalog,/\.shop\.shop-hidden\s*\{\s*display: none;/)
assert.match(catalog,/@tap="openCart"/)
assert.match(catalog,/@tap="openStore">门店资质/)
assert.match(catalog,/@tap="closeStore"/)
for (const field of ['store.operator','store.hours','store.contact','certificate.name','certificate.number','viewStoreFile(certificate.fileId)']) {
  assert.ok(catalog.includes(field),`missing public information: ${field}`)
}
const component = {value:null}, hooksByName = {}, actions = []
const script=menu.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
new Function('ref','onShow','onReady','onHide','onBackPress',script)(()=>component,fn=>hooksByName.show=fn,fn=>hooksByName.ready=fn,fn=>hooksByName.hide=fn,fn=>hooksByName.back=fn)
hooksByName.show()
let cartOpen=false
component.value={refreshOnShow:()=>actions.push('refresh'), closeStore:()=>actions.push('close'),isCartOpen:()=>cartOpen,closeCart:()=>{cartOpen=false;actions.push('cart-close')}}
assert.equal(hooksByName.back(),false,'normal back is not consumed')
cartOpen=true;assert.equal(hooksByName.back(),true,'cart back is consumed');assert.equal(cartOpen,false);assert.deepEqual(actions,['cart-close']);actions.length=0
hooksByName.ready()
assert.deepEqual(actions,['refresh'],'launch must refresh once after binding the catalog')
hooksByName.hide()
hooksByName.show()
assert.deepEqual(actions,['refresh','close','refresh'])
const orderPage=await readFile(new URL('pages/order/order.vue',root),'utf8')
assert.match(orderPage,/<OrderList ref="orders"/)
assert.match(orderPage,/onShow/)
console.log('PASS: direct catalog launch and return, three tabs, guarded routes, public information and cart')
