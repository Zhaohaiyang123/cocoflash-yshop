import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import * as catalogLogic from '../yshop-drink-uniapp-vue3/components/cocoflash/catalog-logic.mjs'
import * as cartLogic from '../yshop-drink-uniapp-vue3/pages-cocoflash/cart-logic.mjs'
import * as orderLogic from '../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs'
const root=new URL('../yshop-drink-uniapp-vue3/',import.meta.url)
const ref=v=>({value:v}),computed=f=>({get value(){return f()}})
async function setup(path,deps,names){const source=await readFile(new URL(path,root),'utf8');const script=source.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'');return new Function(...Object.keys(deps),script+'\nreturn {'+names+'}')(...Object.values(deps))}
// A failed address reload and a still pending address read must not submit the old quote.
let failAddress=false,waitAddress=false,resolveAddress,requests=[],intent=null,cart=[{skuId:31,boxes:1,selected:true,unitFen:1200}],scope='member'
const snapshot={canSubmit:true,lines:[{skuId:31,boxes:1,unitFen:1200,buyable:true}],role:'RETAIL'}
const deps={ref,computed,onShow:()=>{},...cartLogic,...orderLogic,specification:()=>'',money:String,token:()=>scope==='member',cartScope:()=>scope,takeOwnAddress:()=>'',readCart:()=>cart,readIntent:()=>intent,writeIntent:i=>{intent=i},clearIntent:()=>{intent=null},uni:{redirectTo:()=>{}},call:async(path,method,data)=>{requests.push([path,data]);if(path.startsWith('/address/list')){if(failAddress)throw Error('address unavailable');if(waitAddress)return new Promise(r=>{resolveAddress=r});return [{id:1,isDefault:1}]}if(path.endsWith('/quote'))return {quoteId:'q1',snapshot,retailNotice:{policy:'REQUIRED',version:'v1'},requiresConfirmation:false};if(path.endsWith('/submit'))throw Error('timeout');throw Error(path)}}
const c=await setup('pages-cocoflash/checkout.vue',deps,'load,submit,retryIntent,quote,quoteReady,error,lensAccepted,canSubmitQuote')
await c.load();assert.equal(c.quoteReady.value,true);c.lensAccepted.value=true;assert.equal(c.canSubmitQuote.value,true)
waitAddress=true;const pending=c.load();assert.equal(c.quoteReady.value,false);assert.equal(c.canSubmitQuote.value,false);await c.submit();assert.equal(requests.filter(([p])=>p.endsWith('/submit')).length,0);resolveAddress([{id:1,isDefault:1}]);waitAddress=false;await pending;assert.equal(c.quoteReady.value,true);assert.equal(c.lensAccepted.value,false)
failAddress=true;await c.load();assert.match(c.error.value,/address unavailable/);await c.submit();assert.equal(requests.filter(([p])=>p.endsWith('/submit')).length,0);assert.equal(c.canSubmitQuote.value,false)
failAddress=false;await c.load();assert.equal(c.quoteReady.value,true);assert.equal(c.lensAccepted.value,false);c.lensAccepted.value=true;await c.submit();const original=intent.submissionKey;await c.retryIntent();const sent=requests.filter(([p])=>p.endsWith('/submit'));assert.equal(sent.length,2);assert.equal(sent[0][1].submissionKey,original);assert.equal(sent[1][1].submissionKey,original);assert.equal(cart.length,1)
// One actual sellable specification is not described as partial stock.
let selected=[{skuId:31,boxes:2,selected:true,unitFen:1200}],showHook
const catalogDeps={ref,computed,watch:()=>{},onMounted:()=>{},defineProps:()=>({apiBase:'http://127.0.0.1:48582/app-api'}),defineExpose:()=>{},...catalogLogic,readCart:()=>selected,addToCart:()=>{},buyerToken:()=>'',buyerCall:async()=>{},cookie:{get:()=>''},uni:{getStorageSync:()=>null,removeStorageSync:()=>{},request:o=>{if(o.url.endsWith('/catalog')){o.success({statusCode:200,data:{code:0,data:[{skus:[{id:31,priceFen:1200}]}]}});o.complete()}else o.success({statusCode:200,data:{code:0,data:[]}})}}}
const cat=await setup('components/cocoflash/Catalog.vue',catalogDeps,'productStock,refreshOnShow,cartCount,cartTotal,confirmation')
assert.equal(cat.productStock({skus:[{availableBoxes:1,buyable:true}]}),'有库存');assert.equal(cat.productStock({skus:[{availableBoxes:1,buyable:true},{availableBoxes:0,buyable:false}]}),'部分规格有库存')
cat.confirmation.value='old notice';cat.refreshOnShow();assert.equal(cat.confirmation.value,'');assert.equal(cat.cartCount.value,2);assert.equal(cat.cartTotal.value,2400)
const catSource=await readFile(new URL('components/cocoflash/Catalog.vue',root),'utf8');assert.doesNotMatch(catSource,/confirmation\s*\|\|/);assert.match(catSource,/已选 \{\{ cartCount \}\}/)
const menu=await readFile(new URL('pages/menu/menu.vue',root),'utf8');assert.match(menu,/onShow[\s\S]*refreshOnShow/)
const cartSource=await readFile(new URL('components/cocoflash/CartBody.vue',root),'utf8');assert.match(cartSource,/v-if="loading" class="hint">正在核对商品资料/);assert.match(cartSource,/v-else-if="line\.problem"/)
console.log('PASS: failed and pending address reload block stale submit; fresh quote and original retry; persistent cart total, single SKU and loading labels')
// Returning to the page during an ambiguous submission retains the one in-flight intent.
let releaseSubmit, callsInFlight=0, inFlightIntent=null
const inFlightDeps={...deps,readIntent:()=>inFlightIntent,writeIntent:i=>{inFlightIntent=i},clearIntent:()=>{inFlightIntent=null},call:async(path,method,data)=>{if(path.startsWith('/address/list'))return [{id:1,isDefault:1}];if(path.endsWith('/quote'))return {quoteId:'q2',snapshot,retailNotice:{policy:'NOT_REQUIRED'},requiresConfirmation:false};if(path.endsWith('/submit')){callsInFlight++;return new Promise((resolve,reject)=>{releaseSubmit=()=>reject(Error('timeout'))})}throw Error(path)}}
scope='member';const active=await setup('pages-cocoflash/checkout.vue',inFlightDeps,'load,submit,retryIntent,intent')
await active.load();const submitting=active.submit();await new Promise(r=>setImmediate(r));const activeKey=inFlightIntent.submissionKey;await active.load();await active.retryIntent();assert.equal(callsInFlight,1);releaseSubmit();await submitting;assert.equal(inFlightIntent.submissionKey,activeKey);assert.ok(active.intent.value)
console.log('PASS: return during pending original submission does not start a second request')
// Switching buyers must never replay an earlier buyer's pending submission.
let activeScope='member-a',scopeIntents={},scopeSubmits=0
const crossDeps={...deps,cartScope:()=>activeScope,token:()=>true,readIntent:()=>scopeIntents[activeScope]||null,writeIntent:i=>{scopeIntents[activeScope]=i},clearIntent:()=>{delete scopeIntents[activeScope]},call:async(path,method,data)=>{if(path.startsWith('/address/list'))return [{id:activeScope==='member-a'?1:2,isDefault:1}];if(path.endsWith('/quote'))return {quoteId:'q-'+activeScope,snapshot,retailNotice:{policy:'NOT_REQUIRED'},requiresConfirmation:false};if(path.endsWith('/submit')){scopeSubmits++;throw Error('timeout')}throw Error(path)}}
const cross=await setup('pages-cocoflash/checkout.vue',crossDeps,'load,submit,retryIntent,intent')
await cross.load();await cross.submit();assert.equal(scopeSubmits,1);const oldKey=scopeIntents['member-a'].submissionKey;activeScope='member-b';await cross.retryIntent();assert.equal(scopeSubmits,1);assert.equal(scopeIntents['member-a'].submissionKey,oldKey);assert.equal(cross.intent.value,null)
console.log('PASS: changing account never replays another account original intent')
