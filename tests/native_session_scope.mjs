import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import * as catalogLogic from '../yshop-drink-uniapp-vue3/components/cocoflash/catalog-logic.mjs'
import * as cartLogic from '../yshop-drink-uniapp-vue3/pages-cocoflash/cart-logic.mjs'
import * as center from '../yshop-drink-uniapp-vue3/components/cocoflash/order-center.mjs'
import * as orderLogic from '../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs'
import * as afterLogic from '../yshop-drink-uniapp-vue3/pages-cocoflash/after-sale-logic.mjs'
const root=new URL('../yshop-drink-uniapp-vue3/',import.meta.url), ref=v=>({value:v}), computed=f=>({get value(){return f()}})
async function setup(path,deps,names){const text=await readFile(new URL(path,root),'utf8'),script=text.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'');return new Function(...Object.keys(deps),script+'\nreturn {'+names+'}')(...Object.values(deps))}
let scope='member',signed=true,expire=false,hook,emitted=[]
const common={ref,computed,defineProps:()=>({embedded:false}),defineEmits:()=>()=>{},...center,onUnmounted:()=>{},onShow:()=>{},onMounted:()=>{},defineExpose:()=>{},token:()=>signed,cartScope:()=>scope,...catalogLogic,...cartLogic,...orderLogic,...afterLogic}
const no='1234567890123456789', order={orderCreated:true,orderNo:no,state:'WAIT_PAY',lines:[]}
const centerPage=order=>({list:[{order,category:'PAY',statusText:'待付款'}],total:1,counts:{ALL:1,PAY:1,SHIP:0,RECEIVE:0,REVIEW:0,AFTER_SALE:0,CLOSED:0}})
const expireSession=()=>{scope='guest';signed=false;throw Error('expired')}
const list=await setup('components/cocoflash/OrderList.vue',{...common,call:async()=>expire?expireSession():centerPage(order)},'load,orders,signed')
await list.load();assert.equal(list.orders.value.length,1);expire=true;await list.load();assert.equal(list.orders.value.length,0);assert.equal(list.signed.value,false)
scope='member';signed=true;expire=false
const d={...common,watch:()=>{},onPullDownRefresh:()=>{},onLoad:f=>{hook=f},onUnmounted:()=>{},setInterval:()=>1,clearInterval:()=>{},catalogApiBase:'http://127.0.0.1:48582/app-api',uni:{},readIntent:()=>null,clearIntent:()=>{},retainCancelledIntent:()=>false,markSubmitted:()=>false,wasSubmitted:()=>false,wasRetained:()=>false,wasRestored:()=>false,readRestoreIntent:()=>null,markShortages:()=>{},call:async p=>{if(expire)return expireSession();if(p.includes('/detail?'))return order;if(p.includes('/shipment?'))return {orderNo:no,state:'UNKNOWN',orderedBoxes:0,shippedBoxes:null,outstandingBoxes:null,packages:[]};throw Error(p)}}
const detail=await setup('pages-cocoflash/order-detail.vue',d,'load,order,error');hook({orderNo:no});await detail.load();assert.equal(detail.order.value.orderNo,no);expire=true;await detail.load();assert.equal(detail.order.value,null);assert.match(detail.error.value,/登录/)
scope='member';signed=true;expire=false
let linesByScope={member:[{skuId:1,boxes:1,selected:true}],guest:[{skuId:2,boxes:2,selected:true}]}
const cart=await setup('components/cocoflash/CartBody.vue',{...common,catalogApiBase:'http://127.0.0.1:48582/app-api',readCart:()=>linesByScope[scope],readBlocked:()=>({}),readGuestCart:()=>linesByScope.guest,reconcileBlockedQuote:()=>{},call:async(p)=>{if(expire&&scope==='member')return expireSession();if(p.includes('/catalog'))return [];if(p.includes('/address/list'))return [];throw Error(p)}},'refresh,lines,loading')
await cart.refresh();assert.equal(cart.lines.value[0].skuId,1);expire=true;await cart.refresh();assert.equal(cart.lines.value[0].skuId,2);assert.equal(cart.loading.value,false)
scope='member';signed=true;expire=false
const catalog=await setup('components/cocoflash/Catalog.vue',{
  ref, computed, ...catalogLogic, defineExpose:()=>{}, watch:()=>{}, defineProps:()=>({apiBase:'http://127.0.0.1:48582/app-api'}),
  cookie:{get:()=>''}, readCart:()=>linesByScope[scope], buyerToken:()=>signed?'member':'',
  buyerCall:async()=>expire?expireSession():{role:'RETAIL'},
  uni:{request:o=>{o.success({statusCode:200,data:{code:0,data:[]}});o.complete?.()}}
},'refreshOnShow,cartCount,identity')
catalog.refreshOnShow()
await new Promise(r=>setImmediate(r))
assert.equal(catalog.cartCount.value,1)
assert.equal(catalog.identity.value,'消费者')
expire=true
catalog.refreshOnShow()
await new Promise(r=>setImmediate(r))
assert.equal(catalog.cartCount.value,2)
assert.equal(catalog.identity.value,'访客')
scope='member';signed=true;expire=false
const props={order:{...order,lines:[]},shipment:null};let watcher
const after=await setup('components/cocoflash/AfterSale.vue',{...common,watch:(f,cb)=>{watcher=cb;cb()},defineProps:()=>props,defineEmits:()=>event=>emitted.push(event),uni:{getStorageSync:()=>null},call:async()=>{if(expire)return expireSession();return []}},'loadCases,editing,details,current')
await new Promise(r=>setImmediate(r));after.editing.value=true;after.details.value='private draft';expire=true;await after.loadCases();assert.equal(after.editing.value,false);assert.equal(after.details.value,'');assert.equal(after.current.value,null);assert.deepEqual(emitted,['session-change'])
console.log('PASS: expiry clears or resynchronizes order list, order detail, cart, catalog and after-sale draft')
// A late response from another account must not clear the newly loaded account.
scope='member-a';signed=true;let releaseOld
const raceList=await setup('components/cocoflash/OrderList.vue',{...common,call:async()=>scope==='member-a'?new Promise(r=>{releaseOld=r}):centerPage({...order,orderNo:'1234567890123456788'})},'load,orders,signed')
const oldList=raceList.load();scope='member-b';await raceList.load();releaseOld(centerPage(order));await oldList
assert.equal(raceList.orders.value[0].order.orderNo,'1234567890123456788');assert.equal(raceList.signed.value,true)
console.log('PASS: delayed prior-account list cannot repaint or clear current account')
// An action taken after a switch resynchronizes instead of using prior private data.
scope='member-a';signed=true;expire=false;emitted=[]
const guardProps={order:{...order,lines:[]},shipment:null}
const guarded=await setup('components/cocoflash/AfterSale.vue',{...common,watch:(f,cb)=>cb(),defineProps:()=>guardProps,defineEmits:()=>event=>emitted.push(event),uni:{getStorageSync:()=>null},call:async()=>[]},'setCount,counts')
await new Promise(r=>setImmediate(r));scope='member-b';guarded.setCount('old-line',1);assert.deepEqual(guarded.counts.value,{});assert.deepEqual(emitted,['session-change'])
console.log('PASS: prior-account after-sale action is blocked and requests rescope')
