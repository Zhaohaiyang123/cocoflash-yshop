import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { specification } from '../yshop-drink-uniapp-vue3/pages-cocoflash/after-sale-logic.mjs'
import { isOriginalOrder, orderReason, stateText, orderStateText } from '../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs'
import { selectedLines, validQuote, changes, noOrderCreated, noOrderResult, quoteMatchesSelection } from '../yshop-drink-uniapp-vue3/pages-cocoflash/cart-logic.mjs'
const text=await readFile(new URL('../yshop-drink-uniapp-vue3/pages-cocoflash/checkout.vue',import.meta.url),'utf8')
const script=text.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
let saved=null, submitCalls=[], response='timeout', quoteCounter=0
const snapshot={role:'STORE',lines:[{skuId:1,displayName:'A',boxes:1,unitFen:1000,lineFen:1000,buyable:true}],boxes:1,missingBoxes:0,goodsFen:1000,freightFen:800,totalFen:1800,canSubmit:true}
const deps={ref:v=>({value:v}),computed:f=>({get value(){return f()}}),onShow:()=>{},specification,isOriginalOrder,orderReason,stateText,orderStateText,token:()=>true,takeOwnAddress:()=>'',cartScope:()=> 'member-one',clearIntent:()=>{saved=null},readCart:()=>[{skuId:1,boxes:1,unitFen:1000,selected:true}],readIntent:()=>saved,writeIntent:i=>{saved=structuredClone(i)},selectedLines,validQuote,changes,noOrderCreated,noOrderResult,quoteMatchesSelection,money:n=>String(n),uni:{redirectTo:()=>{}}}
deps.call=async(path,method,data)=>{if(path.startsWith('/address/list'))return [{id:1,isDefault:1}];if(path.endsWith('/quote'))return {quoteId:'q'+(++quoteCounter),snapshot,requiresConfirmation:false};if(path.endsWith('/submit')){submitCalls.push(data);if(response==='timeout')throw new Error('network');if(response==='changed')return {code:'QUOTE_CHANGED_BEFORE_ORDER',orderCreated:false};if(response==='ambiguous')return {code:'QUOTE_CHANGED_BEFORE_ORDER'};return {orderNo:'1234567890123456789',orderCreated:true,state:'PENDING'}};throw Error('unexpected path')}
const names=Object.keys(deps);const make=new Function(...names,script+'\nreturn {load,submit,retryIntent,quote,intent,order,error,needsConfirmation,acceptChange}')
const vm=make(...Object.values(deps));await vm.load();assert.equal(vm.quote.value.quoteId,'q1')
await vm.submit();assert.ok(saved);assert.equal(vm.order.value,null);const key=saved.submissionKey
response='ambiguous';await vm.retryIntent();assert.equal(saved.submissionKey,key);assert.equal(vm.order.value,null)
response='changed';await vm.retryIntent();assert.equal(saved,null);assert.equal(vm.needsConfirmation.value,true);assert.equal(vm.quote.value.quoteId,'q2')
vm.acceptChange();response='success';await vm.submit();assert.equal(saved.orderNo,'1234567890123456789');assert.equal(vm.order.value.orderNo,'1234567890123456789');assert.equal(submitCalls[0].submissionKey,submitCalls[1].submissionKey);assert.equal(submitCalls[1].submissionKey,submitCalls[2].submissionKey);assert.notEqual(submitCalls[3].submissionKey,key)
console.log('PASS: initial quote, timeout retry same key, ambiguous response retained, definitive uncreated result reconfirmed, real returned order (5 groups)')
let currentScope='member-one', releaseOld
const d2={...deps,cartScope:()=>currentScope,readIntent:()=>null}
d2.call=async(path,method,data)=>{
  if(path.startsWith('/address/list'))return [{id:currentScope==='member-one'?1:2,isDefault:1}]
  if(path.endsWith('/quote')){
    if(currentScope==='member-one')return new Promise(resolve=>{releaseOld=()=>resolve({quoteId:'old-private',snapshot,requiresConfirmation:false})})
    return {quoteId:'new-member',snapshot,requiresConfirmation:false}
  }
  throw Error('unexpected path')
}
const switched=make(...names.map(name=>d2[name]));const pending=switched.load();await new Promise(r=>setImmediate(r));currentScope='member-two';await switched.load();releaseOld();await pending;await new Promise(r=>setImmediate(r));assert.equal(switched.quote.value.quoteId,'new-member')
console.log('PASS: delayed prior-member quote cannot replace current-member quote (1 group)')
let usedAddress
const d3={...deps,takeOwnAddress:()=> '2',readIntent:()=>null}
d3.call=async(path,method,data)=>{if(path.startsWith('/address/list'))return [{id:1,isDefault:1},{id:2,isDefault:0}];if(path.endsWith('/quote')){usedAddress=data.addressId;return {quoteId:'selected',snapshot,requiresConfirmation:false}}throw Error('unexpected path')}
const selectedCheckout=make(...names.map(name=>d3[name]));await selectedCheckout.load();assert.equal(usedAddress,2)
console.log('PASS: returning selected own address is sent for a new quote (1 group)')
// A changed selection cannot submit a quote from an earlier cart.
let currentCart=[{skuId:1,boxes:1,unitFen:1000,selected:true}], submitCount=0
const staleDeps={...deps,readIntent:()=>null,readCart:()=>currentCart,writeIntent:()=>{submitCount++}}
const stale=make(...names.map(n=>staleDeps[n]));await stale.load();currentCart=[{skuId:1,boxes:2,unitFen:1000,selected:true}];await stale.submit();assert.equal(submitCount,0);assert.match(stale.error.value,/选货已变化/)
assert.equal(noOrderResult({code:'NATIVE_ORDER_UNAVAILABLE',orderCreated:false}),'unavailable')
assert.equal(noOrderResult({code:'NATIVE_ORDER_UNAVAILABLE'}),'')
console.log('PASS: stale cart quote blocked and disabled result requires explicit no-order proof')
let disabledIntent=null, disabledResponse={code:'NATIVE_ORDER_UNAVAILABLE',orderCreated:false}
const disabledDeps={...deps,readIntent:()=>disabledIntent,writeIntent:i=>{disabledIntent=structuredClone(i)},clearIntent:()=>{disabledIntent=null}}
disabledDeps.call=async(path,method,data)=>{if(path.startsWith('/address/list'))return [{id:1,isDefault:1}];if(path.endsWith('/quote'))return {quoteId:'enabled-quote',snapshot,requiresConfirmation:false};if(path.endsWith('/submit'))return disabledResponse;throw Error(path)}
const disabled=make(...names.map(n=>disabledDeps[n]));await disabled.load();await disabled.submit();assert.equal(disabledIntent,null);assert.match(disabled.error.value,/未创建订单/)
disabledResponse={code:'NATIVE_ORDER_UNAVAILABLE'};await disabled.submit();assert.ok(disabledIntent);assert.match(disabled.error.value,/继续确认原提交/)
console.log('PASS: explicit disabled no-order clears intent; ambiguous disabled result keeps original intent')

// Same SKU and quantity do not establish the original item or the chosen options.
{
 const savedLine={skuId:802,productId:92,values:{shade_2:'灰',lens_power:'-1.25'},boxes:2,selected:true,unitFen:2100,
   dimensions:[{key:'shade_2',name:'花色'},{key:'lens_power',name:'Power',displayLabel:'Power',unit:'D'}]}
 const quoted={skuId:802,productId:92,values:{lens_power:'-1.25',shade_2:'灰'},boxes:2,unitFen:2100,buyable:true}
 console.log('RAW mapped quote',quoted)
 let basket, reply, beforeReply, sent=0, intents=0
 const checkoutDeps={...deps,readCart:()=>basket,readIntent:()=>null,writeIntent:()=>{intents++},
   call:async(path,method,data)=>{
     if(path.startsWith('/address/list'))return [{id:1,isDefault:1}]
     if(path.endsWith('/quote')){
       assert.deepEqual(data.lines,[{skuId:802,boxes:2}],'request must send only original SKU and quantity')
       beforeReply?.()
       return {quoteId:'grouped',snapshot:{canSubmit:true,lines:[reply]}}
     }
     if(path.endsWith('/submit')){sent++;return {code:'NATIVE_ORDER_UNAVAILABLE',orderCreated:false}}
     throw Error(path)
   }}
 const newCheckout=new Function(...names,script+'\nreturn {load,quote,canSubmitQuote,error,submit,formatValues}')
 async function open(change={},during){
   basket=[structuredClone(savedLine)]
   reply={...quoted,...change}
   beforeReply=during
   const page=newCheckout(...names.map(n=>checkoutDeps[n]))
   await page.load()
   return page
 }
 for (const patch of [
   {productId:91}, {productId:null}, {values:null}, {values:{shade_2:'灰'}},
   {values:{shade_2:'棕',lens_power:'-1.25'}}, {values:{...quoted.values,new_option:'X'}}
 ]) {
   const mismatch=await open(patch)
   assert.equal(mismatch.canSubmitQuote.value,false,'mismatched grouped quote accepted')
   assert.match(mismatch.error.value,/选货已变化/)
   await mismatch.submit()
 }
 const delayed=await open({},()=>{basket[0].values.lens_power='-2.00'})
 assert.equal(delayed.canSubmitQuote.value,false,'basket changed while quoting')
 assert.match(delayed.error.value,/选货已变化/)
 const bothChanged=await open({productId:91},()=>{basket[0].productId=91})
 assert.equal(bothChanged.canSubmitQuote.value,false,'response must still match original request')
 for (const patch of [{productId:91},{values:{shade_2:'棕',lens_power:'-1.25'}},{selected:false},{selectionReview:{}}]) {
   const stale=await open()
   assert.equal(stale.canSubmitQuote.value,true)
   Object.assign(basket[0],patch)
   assert.equal(stale.canSubmitQuote.value,false,'prior quote must not authorize a remapped selection')
   await stale.submit()
   assert.match(stale.error.value,/选货已变化/)
 }
 assert.equal(intents,0)
 assert.equal(sent,0)
 const valid=await open()
 const display=valid.quote.value.snapshot.lines[0]
 assert.match(valid.formatValues(display.values,display.dimensions),/Power \(D\): -1.25/)
 assert.equal(valid.canSubmitQuote.value,true)
 await valid.submit()
 assert.equal(intents,1)
 assert.equal(sent,1)
 console.log('PASS: mapped quote retained labels, rejected stale identities before and after the response, and preserved the wire selection')
}
