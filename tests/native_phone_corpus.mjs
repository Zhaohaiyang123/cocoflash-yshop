import assert from 'node:assert/strict'
import {readFileSync as read} from 'node:fs'
import vm from 'node:vm'
import * as cartLogic from '../yshop-drink-uniapp-vue3/pages-cocoflash/cart-logic.mjs'
import * as orderLogic from '../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs'
import * as catalogLogic from '../yshop-drink-uniapp-vue3/components/cocoflash/catalog-logic.mjs'
const base='http://127.0.0.1:48712/app-api'
const folder=new URL('../yshop-drink-uniapp-vue3/pages-cocoflash/',import.meta.url)
const ref=value=>({value}), computed=cb=>({get value(){return cb()}})
const environment={ref,computed,onMounted(){},onShow(){},defineExpose(){},catalogApiBase:base,...cartLogic,...orderLogic,...catalogLogic}
function load(file, vars, names, mutation) {
  let source=read(new URL(file,folder),'utf8')
  if(file.endsWith('.vue')) source=source.match(/<script setup>([\s\S]*?)<\/script>/)[1]
  source=source.replace(/^import .+$/gm,'').replace(/^export /gm,'')
  if(mutation){assert.ok(source.includes(mutation[0]));source=source.replace(...mutation)}
  if(file==='checkout.vue') source += "\nfunction seedProbe(){loadedScope='u1';quoteAddress='old-address';addresses.value=[{id:'old-address'}];quoteReady.value=true}"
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
  let intent=null, paths=[], cache=[example], requests=[]
  const ui=load('checkout.vue',{token:()=> 'synthetic',cartScope:()=> 'u1',takeOwnAddress:()=>null,readCart:()=>cache,readIntent:()=>intent,writeIntent:i=>intent=i,clearIntent:()=>intent=null,call:async(p,m,payload)=>{requests.push([p,payload]);return reply(p)},uni:{redirectTo:({url})=>paths.push(url)},specification:()=>''},['submit','retryIntent','load','quote','error','intent','lensAccepted','seedProbe'],patch)
  ui.seedProbe();ui.quote.value={quoteId:'original-quote',snapshot:{canSubmit:true,lines:[example]},retailNotice:{policy:'NOT_REQUIRED'}}
  return {ui,requests,get intent(){return intent},cache}
}
await check('disabled checkout explicitly reports no order and preserves selected item',async()=>{const c=checkout(()=>({code:'NATIVE_ORDER_UNAVAILABLE',orderCreated:false}));await c.ui.submit();assert.equal(c.intent,null);assert.match(c.ui.error.value,/下单暂未开放/);assert.equal(c.cache.length,1)})
async function unknown(patch){const c=checkout(()=>{throw Error('timeout')},patch);await c.ui.submit();const key=c.intent?.submissionKey;assert.ok(key);await c.ui.retryIntent();assert.deepEqual(c.requests.map(x=>[x[1].quoteId,x[1].submissionKey]),[['original-quote',key],['original-quote',key]]);assert.equal(c.cache.length,1)}
await check('lost submit reply retains cart and reuses exact quote and submission key',()=>unknown())
await mutation('planted clearing uncertain intent',()=>unknown(["if(attempt===loadGeneration&&requestScope===cartScope())error.value=(e.message||'提交结果待确认')","clearIntent();if(attempt===loadGeneration&&requestScope===cartScope())error.value=(e.message||'提交结果待确认')"]))
await check('unavailable address list after return blocks use of old checkout quote',async()=>{
  let unavailable=false
  const c=checkout(p=>{
    if(p.startsWith('/address/list')){
      if(unavailable)throw Error('address list unavailable')
      return [{id:'old-address',isDefault:1}]
    }
    if(p.endsWith('/quote'))return {quoteId:'prior-address-quote',snapshot:{canSubmit:true,lines:[example]},retailNotice:{policy:'NOT_REQUIRED'}}
    return {code:'NATIVE_ORDER_UNAVAILABLE',orderCreated:false}
  })
  await c.ui.load();assert.equal(c.ui.quote.value.quoteId,'prior-address-quote')
  unavailable=true;await c.ui.load();assert.match(c.ui.error.value,/address list unavailable/)
  await c.ui.submit();assert.equal(c.requests.filter(([p])=>p.endsWith('/submit')).length,0)
})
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
console.log('TOTAL',ok,fail);if(fail)process.exitCode=1
