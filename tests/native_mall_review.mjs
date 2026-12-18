import assert from 'node:assert/strict'
import {readFileSync as read} from 'node:fs'
import vm from 'node:vm'
import * as cartLogic from '../yshop-drink-uniapp-vue3/pages-cocoflash/cart-logic.mjs'
import * as orderLogic from '../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs'
import * as catalogLogic from '../yshop-drink-uniapp-vue3/components/cocoflash/catalog-logic.mjs'
const base='http://127.0.0.1:48712/app-api'
const folder=new URL('../yshop-drink-uniapp-vue3/pages-cocoflash/',import.meta.url)
const ref=value=>({value}), computed=cb=>({get value(){return cb()}})
const environment={ref,computed,defineProps:()=>({embedded:false}),defineEmits:()=>()=>{},onMounted(){},onShow(){},defineExpose(){},catalogApiBase:base,...cartLogic,...orderLogic,...catalogLogic}
function load(file, vars, names, mutation) {
  let source=read(file==='cart.vue' ? new URL('../components/cocoflash/CartBody.vue',folder) : new URL(file,folder),'utf8')
  if(file.endsWith('.vue')) source=source.match(/<script setup>([\s\S]*?)<\/script>/)[1]
  source=source.replace(/^import .+$/gm,'').replace(/^export /gm,'')
  if(mutation){assert.ok(source.includes(mutation[0]));source=source.replace(...mutation)}
  return vm.runInNewContext(source+'\n;({'+names.join(',')+'})',{...environment,...vars})
}
let ok=0,fail=0
async function check(name,fn){try{await fn();console.log('PASS',name);ok++}catch(e){console.log('FAIL',name,e.message);fail++}}
async function mutation(name,fn){await check(name,()=>assert.rejects(async()=>fn(),{name:'AssertionError'}))}
function storage(){const s=new Map();return { getStorageSync:k=>s.get(k), setStorageSync:(k,v)=>s.set(k,v),removeStorageSync:k=>s.delete(k)}}
function cart(uni,patch){return load('cart-store.js',{uni},['cartScope','addToCart','writeCart','readCart','markShortages','readBlocked','reconcileBlockedQuote','readGuestCart','importGuestCart'],patch)}
const lens={skuId:31,productId:7,displayName:'Synthetic blue',values:{},unitFen:1200}
const bag={skuId:32,productId:8,displayName:'Synthetic bag',values:{},unitFen:1800}
const auth=(uni,id)=>{uni.setStorageSync('catalogTokenOrigin',new URL(base).origin);uni.setStorageSync('catalogAccessToken','X'+id);uni.setStorageSync('catalogMemberId',id)}
const example={...lens,boxes:1,selected:true}; console.log('RAW',JSON.stringify(example))
function stock(patch){const c=cart(storage(),patch);c.addToCart(lens,1);c.addToCart(bag,1);c.markShortages([{skuId:31,missingBoxes:1}]);c.writeCart(c.readCart().filter(x=>x.skuId!==31));c.addToCart(lens,1);assert.ok(c.readBlocked()['31']);assert.equal(c.readCart().length,2);c.reconcileBlockedQuote({snapshot:{lines:[{skuId:31,boxes:2,buyable:true}]}},[{skuId:31,boxes:1}]);assert.ok(c.readBlocked()['31']);c.reconcileBlockedQuote({snapshot:{lines:[{skuId:31,boxes:1,buyable:true}]}},[{skuId:31,boxes:1}]);assert.equal(c.readBlocked()['31'],undefined)}
await check('persist shortage after remove/re-add; mismatched quote fails, new exact quote clears; unaffected line stays',()=>stock())
await mutation('planted omitted shortage write',()=>stock(["blocked[String(item.skuId)]='库存不足，请重新核对'","void item"]))
await check('guest storage stays separate until explicit transfer; other member gets empty cart',()=>{const u=storage(),c=cart(u);c.addToCart(lens,1);auth(u,44);assert.equal(c.readCart().length,0);assert.equal(c.readGuestCart().length,1);c.importGuestCart();assert.equal(c.readCart()[0].skuId,31);assert.equal(c.readGuestCart().length,0);auth(u,45);assert.equal(c.readCart().length,0)})
async function accountExpired(patch){let tok='old';const ui=load('account.vue',{token:()=>tok,call:async()=>{tok='';throw Error('expired')}},['refresh','signed','identity'],patch);await ui.refresh();assert.equal(ui.signed.value,false);assert.equal(ui.identity.value,'身份待核实')}
await check('account 401 returns guest layout',()=>accountExpired())
await mutation('planted lost account expiry refresh',()=>accountExpired(['if (token() !== access) { await refresh(); return } error.value','if (false) { await refresh(); return } error.value']))
await check('account delayed old identity cannot overwrite the new one',async()=>{let tok='older',done;const ui=load('account.vue',{token:()=>tok,call:p=>p.endsWith('mine')&&tok==='older'?new Promise(r=>done=r):Promise.resolve({role:'RETAIL'})},['refresh','identity']);const old=ui.refresh();tok='newer';await ui.refresh();done({state:'SUSPENDED'});await old;assert.equal(ui.identity.value,'消费者')})
function checkout(reply,patch){
  let scope='u1', address='a1', banned=false, local=new Map(), paths=[], notices=[], cache=[{...example}], requests=[]
  const result=(quoteId='fresh',retailNotice={policy:'NOT_REQUIRED'})=>({quoteId,snapshot:{canSubmit:true,lines:[example]},retailNotice})
  const ui=load('checkout.vue',{token:()=>scope,cartScope:()=>scope,takeOwnAddress:()=>null,readCart:()=>cache,readIntent:()=>local.get(scope),writeIntent:i=>local.set(scope,i),clearIntent:()=>local.delete(scope),retainCancelledIntent:o=>{if(o.state==='CANCELLED'&&local.get(scope)?.orderNo===o.orderNo){local.delete(scope);return true}return false},call:async(p,m,payload)=>{requests.push([p,payload]);if(p.startsWith('/address/list')){if(banned)throw Error('address list unavailable');return [{id:address,isDefault:1}]};return reply(p,payload,result)},uni:{redirectTo:({url})=>paths.push(url),showToast:o=>notices.push(o)},specification:()=>''},['submit','retryIntent','load','quote','error','intent','lensAccepted','canSubmitQuote','addresses'],patch)
  return {ui,requests,local,paths,notices,submits:()=>requests.filter(x=>x[0].endsWith('/submit')),setScope:v=>scope=v,breakAddress:v=>banned=v,address:v=>address=v,get intent(){return local.get(scope)},cache}
}
await check('disabled checkout explicitly reports no order and preserves selected item',async()=>{const c=checkout((p,data,result)=>p.endsWith('/quote')?result():{code:'NATIVE_ORDER_UNAVAILABLE',orderCreated:false});await c.ui.load();await c.ui.submit();assert.equal(c.intent,undefined);assert.match(c.ui.error.value,/下单暂未开放/);assert.equal(c.cache.length,1)})
async function unknown(patch){const c=checkout((p,data,result)=>{if(p.endsWith('/quote'))return result();throw Error('timeout')},patch);await c.ui.load();await c.ui.submit();const key=c.intent?.submissionKey;assert.ok(key);await c.ui.load();await c.ui.retryIntent();assert.deepEqual(c.submits().map(x=>[x[1].quoteId,x[1].submissionKey]),[['fresh',key],['fresh',key]]);assert.equal(c.cache.length,1)}
await check('lost submit reply retains cart and reuses exact quote and submission key',()=>unknown())
await mutation('planted clearing uncertain intent',()=>unknown(["if(attempt===loadGeneration&&requestScope===cartScope())error.value=(e.message||'提交结果待确认')","clearIntent();if(attempt===loadGeneration&&requestScope===cartScope())error.value=(e.message||'提交结果待确认')"]))
async function addressBreak(patch){
  const c=checkout((p,data,result)=>p.endsWith('/quote')?result(data.addressId,{policy:'REQUIRED',version:'n1'}):{code:'NATIVE_ORDER_UNAVAILABLE',orderCreated:false},patch)
  await c.ui.load();assert.equal(c.ui.quote.value.quoteId,'a1');c.ui.lensAccepted.value=true;assert.equal(c.ui.canSubmitQuote.value,true)
  c.breakAddress(true);const pending=c.ui.load();assert.equal(c.ui.canSubmitQuote.value,false);await c.ui.submit();assert.equal(c.submits().length,0);await pending
  assert.match(c.ui.error.value,/address list unavailable/);await c.ui.submit();assert.equal(c.submits().length,0);assert.equal(c.ui.addresses.value.length,0)
  c.breakAddress(false);c.address('a2');await c.ui.load();assert.equal(c.ui.quote.value.quoteId,'a2');assert.equal(c.ui.lensAccepted.value,false);await c.ui.submit();assert.equal(c.submits().length,0)
  c.ui.lensAccepted.value=true;assert.equal(c.ui.canSubmitQuote.value,true);await c.ui.submit();assert.equal(c.submits()[0][1].quoteId,'a2')
}
await check('pending and failed address reload block direct submit, fresh address quote restores with new consent',()=>addressBreak())
await mutation('planted bypass of direct submit guard',()=>addressBreak(["if(!canSubmitQuote.value){error.value='请重新核对收货地址、价格与库存';return}",'void 0;']))
await check('late first account submission cannot redirect or overwrite the new account intent',async()=>{
 let finish
 const c=checkout((p,data,result)=>p.endsWith('/quote')?result():new Promise(r=>finish=r))
 await c.ui.load();const first=c.ui.submit();const old=c.intent.submissionKey
 c.setScope('u2')
 c.local.set('u2',{quoteId:'user-two',submissionKey:'known-two',orderNo:null})
 await c.ui.load();finish({orderNo:'123',orderCreated:true});await first
 assert.equal(c.paths.length,0);assert.equal(c.local.get('u1').submissionKey,old);assert.equal(c.intent.submissionKey,'known-two')
})
await check('cancelled original re-quotes with notice and no repeat submit',async()=>{
 const number='1234567890123456789'
 const c=checkout((p,data,result)=>p.includes('/detail?')?{orderNo:number,orderCreated:true,state:'CANCELLED',reason:'商品正在处理上一笔订单，请稍后重新下单'}:result())
 c.local.set('u1',{orderNo:number,quoteId:'old',submissionKey:'old'})
 await c.ui.load()
 assert.equal(c.submits().length,0);assert.equal(c.paths.length,0)
 assert.equal(c.ui.quote.value.quoteId,'fresh')
 assert.equal(c.notices[0].title,'商品上一笔订单处理中，选货已保留')
})
await check('changed basket guards submission even with former actionable quote',async()=>{const c=checkout((p,data,result)=>result());await c.ui.load();assert.equal(c.ui.canSubmitQuote.value,true);c.cache[0].boxes=2;await c.ui.submit();assert.equal(c.submits().length,0)})
await check('payment deadline is strict and qualification hold cannot start payment',()=>{const t=Date.parse('2026-12-12T12:00:00Z');const o={state:'WAIT_PAY',canPay:true,paymentDeadline:t};assert.equal(orderLogic.canStartPayment(o,t-1),true);assert.equal(orderLogic.canStartPayment(o,t),false);assert.equal(orderLogic.canStartPayment({...o,state:'QUALIFICATION_HOLD'},t-1),false)})
function shipment(checker){
 const when='2026-12-12T12:00:00Z', order={orderNo:'789',lines:[{lineId:'blue',boxes:3}]}
 const data={orderNo:'789',orderedBoxes:3,shippedBoxes:2,outstandingBoxes:1,state:'PARTIAL',
 packages:['A','B'].map(id=>({parcelId:id,trackingNo:'WAY-'+id,dispatchedAt:when,lines:[{lineId:'blue',boxes:1}]}))}
 assert.equal(checker(data,order),true)
 assert.equal(checker({...data,state:'SHIPPED'},order),false)
 assert.equal(checker({...data,packages:[{...data.packages[0],dispatchedAt:null},data.packages[1]]},order),false)
 assert.equal(checker({...data,packages:[data.packages[0],data.packages[0]]},order),false)
 assert.equal(orderLogic.orderStateText({state:'PAID_WAIT_WAREHOUSE',handoffNo:'job',warehouseAcceptedAt:null}),'已付款，仓库接单待核实')
 assert.equal(orderLogic.orderStateText({state:'PAID_WAIT_WAREHOUSE',handoffNo:'job',warehouseAcceptedAt:when}),'已付款，仓库已接单')
}
await check('two dispatched distinct parcels with outstanding item; label-only and false completed readings rejected',()=>shipment(orderLogic.validShipment))
await mutation('planted acceptance of preassigned parcel without dispatch time',()=>shipment(load('order-logic.mjs',{},['validShipment'],[' || p.dispatchedAt == null || parseServerTime(p.dispatchedAt) == null','']).validShipment))
await check('catalog role/availability copy separates full and partial stock and missing price',()=>{
 const source=read(new URL('../components/cocoflash/Catalog.vue',folder),'utf8')
 const productStockSource=source.match(/function productStock\(p\) \{[\s\S]*?\n\}/)[0]
 const stock=vm.runInNewContext(productStockSource+';productStock')
 const usable={availableBoxes:1,buyable:true}, constrained={availableBoxes:1,buyable:false}
 assert.equal(stock({skus:[usable]}),'有库存');assert.equal(stock({skus:[usable,constrained]}),'部分规格有库存')
 assert.equal(stock({skus:[constrained]}),'购买条件待核对')
 assert.match(catalogLogic.availability({availableBoxes:1,buyable:false,priceFen:null}),/价格/)
})
async function loginPolicy(patch){
 const approved='https://mall.example.invalid/app-api'
 const requestLog=[]
 const uni=storage()
 uni.request=o=>{requestLog.push(o);o.success({statusCode:200,data:{code:0,data:{accessToken:'fixture-token',userId:72}}})}
 const configure=url=>load('buyer-api.js',{uni,catalogApiBase:url,localApiOrigin:b=>catalogLogic.localApiOrigin(b,approved),scopedToken:(b,o,t)=>catalogLogic.localApiOrigin(b,approved)===o?t:''},['token','login','wechatLogin'],patch)
 const local=configure(base)
 await assert.rejects(local.wechatLogin('phone','login'),/暂不可用/)
 await local.login('synthetic','synthetic')
 assert.equal(local.token(),'fixture-token');assert.equal(requestLog.length,1)
 assert.ok(requestLog[0].url.endsWith('/member/auth/login'))
 const external=configure(approved)
 await assert.rejects(external.login('synthetic','synthetic'),/仅在本机/)
 await assert.rejects(external.wechatLogin('', 'login'),/未完成微信授权/)
 await assert.rejects(configure('https://other.example.invalid/app-api').wechatLogin('phone','login'),/暂不可用/)
 assert.equal(requestLog.length,1);assert.equal(external.token(),'')
 await external.wechatLogin('phone','login')
 assert.ok(requestLog[1].url.endsWith('/member/auth/weixin-mini-app-login'))
 assert.equal(JSON.stringify(requestLog[1].data),'{"phoneCode":"phone","loginCode":"login"}')
 assert.equal(external.token(),'fixture-token');assert.equal(local.token(),'')
}
await check('actual buyer API local password and approved HTTPS WeChat use separate endpoints and scoped sessions',()=>loginPolicy())
await mutation('planted HTTPS local password allowance',()=>loginPolicy(["if (!isLocalApi(catalogApiBase)) throw new Error('本机体验登录仅在本机服务可用')",'void 0']))
await check('selective guest basket stays selected after transfer and first member quote',async()=>{
 const uni=storage(), c=cart(uni)
 c.addToCart(lens,2);c.addToCart(bag,1)
 c.writeCart(c.readCart().map(x=>({...x,selected:x.skuId===31})))
 assert.equal(c.readCart().length,2);assert.deepEqual(Array.from(cartLogic.selectedLines(c.readCart()),x=>x.skuId),[31])
 auth(uni,44);assert.equal(c.readCart().length,0)
 let modal, calls=[]
 uni.showModal=o=>modal=o.success
 const ui=load('cart.vue',{uni,token:()=> 'fixture-token',...c,call:async(p,_,data)=>{
   calls.push([p,data])
   if(p.startsWith('/product/'))return [{skus:[{id:31,priceFen:1200,buyable:true,availableBoxes:9},{id:32,priceFen:1800,buyable:true,availableBoxes:9}]}]
   if(p.startsWith('/address/'))return [{id:'addr',isDefault:1}]
   return {quoteId:'merge',snapshot:{canSubmit:true,lines:data.lines.map(l=>({...l,buyable:true,unitFen:l.skuId===31?1200:1800}))}}
 },specification:()=>''},['refresh','confirmGuest','selectedCount','estimate'])
 await ui.refresh();ui.confirmGuest();modal({confirm:false});assert.equal(c.readGuestCart().length,2);assert.equal(c.readCart().length,0)
 ui.confirmGuest();modal({confirm:true});await new Promise(r=>setImmediate(r))
 assert.equal(c.readCart().length,2)
 assert.deepEqual({boxes:ui.selectedCount.value,fen:ui.estimate.value,quoted:Array.from(calls.find(x=>x[0].endsWith('/quote'))[1].lines,x=>x.skuId)},{boxes:2,fen:2400,quoted:[31]})
})
await check('selected cart uses current member role quote matching its selected lines and records a blocked line on zero stock',async()=>{
 const uni=storage(), c=cart(uni);auth(uni,44);c.addToCart(lens,2);c.addToCart(bag,1)
 c.writeCart(c.readCart().map(x=>({...x,selected:x.skuId===31})))
 let zero=false
 const ui=load('cart.vue',{uni,token:()=> 'fixture-token',...c,call:async(p,_,data)=>{
   if(p.startsWith('/product/'))return [{skus:[{id:31,priceFen:1000,buyable:!zero,availableBoxes:zero?0:2},{id:32,priceFen:null,buyable:false,availableBoxes:9}]}]
   if(p.startsWith('/address/'))return [{id:'addr',isDefault:1}]
   assert.deepEqual(Array.from(data.lines,x=>x.skuId),[31])
   return {quoteId:'role',snapshot:{role:'STORE',canSubmit:!zero,lines:[{skuId:31,boxes:2,buyable:!zero,unitFen:900}]}}
 },specification:()=>''},['refresh','selectedCount','estimate','canReview'])
 await ui.refresh()
 assert.deepEqual([ui.selectedCount.value,ui.estimate.value,ui.canReview.value],[2,1800,true])
 zero=true;await ui.refresh();assert.equal(ui.canReview.value,false);assert.ok(c.readBlocked()['31'])
})
function parcelTruth(checker){
 const order={orderNo:'942',lines:[{lineId:'a',boxes:3},{lineId:'b',boxes:2}]}
 const dispatch='2026-12-12T08:00:00Z'
 const parcels=[{parcelId:'1',trackingNo:'WAY-1',dispatchedAt:dispatch,lines:[{lineId:'a',boxes:2,lot:null}]},{parcelId:'2',trackingNo:'WAY-2',dispatchedAt:dispatch,lines:[{lineId:'b',boxes:1,lot:null}]}]
 const partial={orderNo:'942',state:'PARTIAL',orderedBoxes:5,shippedBoxes:3,outstandingBoxes:2,packages:parcels,incompleteReason:'批号待核实'}
 assert.equal(checker(partial,order),true)
 assert.equal(checker({...partial,state:'UNKNOWN',shippedBoxes:null,outstandingBoxes:null},order),true)
 assert.equal(checker({...partial,shippedBoxes:4,outstandingBoxes:1},order),false)
 assert.equal(checker({...partial,packages:[parcels[0],{...parcels[1],lines:[{lineId:'a',boxes:2}]}],shippedBoxes:4,outstandingBoxes:1},order),false)
 assert.equal(checker({...partial,packages:[parcels[0],{...parcels[1],trackingNo:'WAY-1'}]},order),false)
}
await check('split parcels remain valid without lots, reject wrong total, line quantity and duplicate waybill',()=>parcelTruth(orderLogic.validShipment))
await mutation('planted parcel total mismatch allowance',()=>parcelTruth(load('order-logic.mjs',{},['validShipment'],['if(data.shippedBoxes != null && total !== data.shippedBoxes)return false','void 0']).validShipment))
function shopping(uni,buyerCall) {
 return load('../components/cocoflash/Catalog.vue',{
   uni, buyerCall, defineProps:()=>({apiBase:base}), watch(){}, cookie:{get:()=>''},
   buyerToken:()=>'',readCart:()=>[example]
 },['refreshOnShow','visible','cartCount','query','openCart','closeCart','cartOpen','categories','changeCategory',
    'openStore','closeStore','store','storeError','storeOpen','viewStoreFile'])
}
await check('guest lands in catalog, searches by name or category and can open cart',()=>{
 const requests=[], nav=[], uni=storage()
 let rows=[]
 uni.setStorageSync('cocoflashCatalogIntent',{query:'stale'})
 uni.navigateTo=opts=>nav.push(opts.url);uni.hideTabBar=()=>nav.push('hide');uni.showTabBar=()=>nav.push('show')
 uni.request=o=>{
   requests.push([o.url,o.header?.Authorization])
   o.success({statusCode:200,data:{code:0,data:o.url.endsWith('/catalog')?rows:[]}})
   o.complete?.()
 }
 const ui=shopping(uni,()=>assert.fail('no extra reads on launch'))
 ui.refreshOnShow()
 assert.equal(ui.visible.value.length,0)
 assert.equal(ui.cartCount.value,1)
 assert.deepEqual(requests,[[base+'/product/cocoflash/catalog',undefined],[base+'/product/cocoflash/categories',undefined]])
 rows=[{displayName:lens.displayName,category:'Lenses',skus:[lens]},{displayName:bag.displayName,category:'Bags',skus:[bag]}]
 ui.refreshOnShow()
 assert.equal(ui.visible.value.length,2)
 ui.query.value=' blue '
 assert.deepEqual(ui.visible.value,[rows[0]])
 ui.query.value='bags'
 assert.deepEqual(ui.visible.value,[rows[1]])
 ui.query.value=''
 ui.changeCategory(ui.categories.value[1])
 assert.deepEqual(ui.visible.value,[rows[0]])
 ui.openCart()
 assert.equal(ui.cartOpen.value,true);ui.closeCart();assert.equal(ui.cartOpen.value,false);assert.deepEqual(nav,['hide','show'])
})
await check('public credentials load on demand, ignore stale results and restrict document viewing',async()=>{
 const id='a'.repeat(32), data={operator:'Test',certificates:[{fileId:id}]}
 const requests=[], downloads=[], opened=[], warnings=[]
 let resolveOld, reply=()=>new Promise(r=>resolveOld=r)
 const uni={downloadFile:o=>downloads.push(o), openDocument:o=>opened.push(o.fileType),
   previewImage:o=>opened.push(o.urls[0]),showToast:o=>warnings.push(o.title)}
 const ui=shopping(uni,(...args)=>{requests.push(args);return reply()})
 assert.equal(requests.length,0)
 const old=ui.openStore()
 assert.deepEqual(requests,[['/product/cocoflash/store-public','GET',undefined,false]])
 ui.closeStore()
 reply=()=>Promise.reject(Error('offline'))
 await ui.openStore()
 assert.match(ui.storeError.value,/暂不可查/)
 reply=()=>null
 await ui.openStore()
 assert.equal(ui.storeError.value,'')
 assert.equal(ui.store.value,null)
 reply=()=>data
 await ui.openStore()
 resolveOld({operator:'Expired'})
 await old
 assert.equal(ui.store.value,data)
 ui.viewStoreFile('../private')
 ui.viewStoreFile('b'.repeat(32))
 assert.equal(downloads.length,0)
 const show=type=>{
   ui.viewStoreFile(id)
   const req=downloads.at(-1)
   assert.equal(req.url,base+'/product/cocoflash/store-public/file/'+id)
   assert.equal(req.header?.Authorization,undefined)
   req.success({statusCode:200,header:{'Content-Type':type},tempFilePath:'fixture'})
 }
 show('application/pdf')
 show('image/png')
 show('text/html')
 assert.deepEqual(opened,['pdf','fixture'])
 assert.equal(warnings.length,1)
 ui.viewStoreFile(id)
 ui.closeStore()
 downloads.at(-1).success({statusCode:200,header:{'Content-Type':'image/jpeg'},tempFilePath:'late'})
 assert.deepEqual(opened,['pdf','fixture'])
 assert.equal(ui.storeOpen.value,false)
 assert.equal(ui.store.value,null)
})
await check('account renewal label respects effective qualification and declined WeChat phone leaves browsing available',async()=>{
 const ui=load('account.vue',{catalogApiBase:'https://mall.example.invalid/app-api',localApiOrigin:()=> 'https://mall.example.invalid',token:()=> 'synthetic',call:async p=>p.endsWith('/buyer')?{role:'RETAIL',state:'EXPIRED'}:{state:'APPROVED'},uni:{login:()=>assert.fail('declined phone must not start login')}},['refresh','action','identity','onPhone','error'])
 await ui.refresh();assert.equal(ui.action.value,'申请续期');assert.equal(ui.identity.value,'消费者')
 await ui.onPhone({detail:{errMsg:'deny'}});assert.match(ui.error.value,/仍可继续浏览/)
})
await check('actual shipment page keeps last verified split result after later malformed read',async()=>{
 let initialize, response
 const order={orderNo:'321',orderCreated:true,state:'PAID',paidAt:'2026-12-12T11:59:00Z',lines:[{lineId:'L',boxes:3,skuId:31,displayName:'Synthetic lens'}]}
 const parcels=['WAY-31','WAY-32'].map((trackingNo,n)=>({parcelId:String(n+1),trackingNo,carrier:'Synthetic carrier',dispatchedAt:'2026-12-12T12:00:00Z',lines:[{lineId:'L',boxes:1,lot:null}]}))
 response={orderNo:'321',state:'PARTIAL',orderedBoxes:3,shippedBoxes:2,outstandingBoxes:1,packages:parcels,incompleteReason:'批号待核实'}
 const ui=load('order-detail.vue',{watch(){},onPullDownRefresh(){},token:()=> 'fixture',cartScope:()=> 'member',onLoad:f=>initialize=f,onUnmounted(){},setInterval:()=>0,readIntent:()=>null,readRestoreIntent:()=>null,wasRestored:()=>false,retainCancelledIntent:()=>false,markSubmitted:()=>false,wasSubmitted:()=>false,wasRetained:()=>false,call:async p=>p.includes('/shipment?')?response:order,specification:()=>''},['load','loadShipment','shipment','shipmentError','shipmentState'])
 initialize({orderNo:'321'});await ui.load();await ui.loadShipment()
 assert.deepEqual(ui.shipment.value?.packages.map(x=>x.trackingNo),['WAY-31','WAY-32'])
 assert.equal(ui.shipment.value.outstandingBoxes,1);assert.equal(ui.shipmentState(ui.shipment.value.state),'部分发货')
 const validResponse=response
 assert.equal(orderLogic.provenShipment({...order,paidAt:undefined},validResponse),false)
 assert.equal(orderLogic.provenShipment(order,{...validResponse,packages:validResponse.packages.map((p,n)=>({...p,parcelId:n+1}))}),false)
 assert.equal(orderLogic.provenShipment(order,{...validResponse,packages:validResponse.packages.map(p=>({...p,carrier:undefined}))}),false)
 response={...validResponse,packages:validResponse.packages.map((p,n)=>({...p,parcelId:n+1,carrier:undefined}))}
 await ui.loadShipment();assert.deepEqual(ui.shipment.value.packages.map(x=>x.trackingNo),['WAY-31','WAY-32']);assert.match(ui.shipmentError.value,/上次确认/)
 response={...validResponse,shippedBoxes:3,outstandingBoxes:0}
 await ui.loadShipment()
 assert.equal(ui.shipment.value.outstandingBoxes,1);assert.match(ui.shipmentError.value,/上次确认/)
})
console.log('TOTAL',ok,fail);if(fail)process.exitCode=1
