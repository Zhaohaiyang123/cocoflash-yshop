import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import * as logic from '../yshop-drink-uniapp-vue3/pages-cocoflash/after-sale-logic.mjs'
import {parseServerTime} from '../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs'

const root = new URL('../yshop-drink-uniapp-vue3/', import.meta.url)
const src = await readFile(new URL('components/cocoflash/AfterSale.vue',root),'utf8')
const script = src.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
const order = {orderNo:'1234567890123456789', paidAt:1760000000000, snapshot:{role:'RETAIL'}, lines:[
  {lineId:'a', boxes:4, unitFen:100}, {lineId:'b', boxes:2, unitFen:200}
]}
const sample = (id,line='a',key='request-01') => ({
  afterSaleNo:id, orderNo:order.orderNo, requestKey:key, remedy:'REFUND_ONLY',
  reasonCode:'QUALITY', details:'', sealed:null, state:'WAIT_STAFF', simulated:true, decision:{version:'1',status:'PENDING_REVIEW',statusText:'待审核',refundText:'待核实',refundNo:'refund-'+id,amountFen:null,reason:null,receiptEventId:null,actions:['CHECK']},
  reservedFen:line==='a'?100:200, approvedFen:null, refund:null, refundNo:'refund-'+id, createdAt:1761000000000, updatedAt:1761000001000,
  lines:[{lineId:line,parcelId:'',boxes:1,unitFen:line==='a'?100:200}]
})
let release, posted, applyCalls=0, list=[sample('old-a'),sample('old-b','a','request-02')]
let applyError=null, listError=false, scope='member-a'
const stored=new Map()
const props={order,shipment:{packages:[{parcelId:'p1',signedAt:null,lines:[{lineId:'a',boxes:4}]}]}}
const deps={
  ...logic, parseServerTime, ref:x=>({value:x}), computed:f=>({get value(){return f()}}),
  watch:(f,cb)=>cb(), defineProps:()=>props, defineEmits:()=>()=>{},
  cartScope:()=>scope, formatServerTime:()=>'',
  uni:{getStorageSync:k=>stored.get(k), setStorageSync:(k,v)=>stored.set(k,v), removeStorageSync:k=>stored.delete(k)},
  call:async(path,method,data)=>{
    if (path.includes('/overview?')) { if (listError) throw Error('offline'); return {cases:list,canApply:true,remaining:[{lineId:'a',parcelId:'',boxes:4,selectable:true},{lineId:'b',parcelId:'',boxes:2,selectable:true}]} }
    if (path.includes('/detail?')) return list[1]
    if (path.endsWith('/apply')) {
      posted=data
      applyCalls++
      if (applyError) throw applyError
      return new Promise(r=>release=r)
    }
    throw Error(path)
  }
}
const vm=new Function(...Object.keys(deps),script+'\nreturn {submit,openCase,listContext,loadCases,counts,current,pending,cases,remaining,available,hasBaseline,error,details,editing,canApply}')(...Object.values(deps))
await new Promise(r=>setImmediate(r))
vm.counts.value={'a:':1}
const applying=vm.submit()
await vm.openCase('old-b',vm.listContext(vm.cases.value.find(x=>x.afterSaleNo==='old-b')))
release({...sample('new-a','a',posted.requestKey),lines:posted.lines.map(x=>({...x,unitFen:100}))})
await applying
assert.equal(vm.current.value.afterSaleNo,'old-b')
assert.equal(vm.cases.value.length,3)
assert.equal(vm.remaining(order.lines[0]),'待核实')
assert.equal(vm.hasBaseline.value,true)
assert.equal(vm.available(order.lines[0]),4)
assert.equal(vm.pending.value,null)
list.push(vm.cases.value.find(x=>x.afterSaleNo==='new-a'))
await vm.loadCases()

vm.counts.value={'a:':1}
const next=vm.submit()
release(sample('wrong-b','b',posted.requestKey))
await next
assert.ok(vm.pending.value)
assert.match(vm.error.value,/待确认/)
const prior=vm.pending.value
applyError=Error('网络中断')
await vm.submit()
assert.deepEqual(vm.pending.value,prior)
applyError=Object.assign(Error('包裹尚未签收'),{afterSaleRefused:true})
await vm.submit()
assert.equal(vm.pending.value,null)
assert.equal(vm.editing.value,true)
assert.equal(vm.counts.value['a:'],1)
assert.match(vm.error.value,/修改后重新提交/)
listError=true
await vm.loadCases()
assert.equal(vm.canApply.value,false)
assert.equal(vm.cases.value.length,3)
assert.match(vm.error.value,/上次读取的记录/)
assert.equal(vm.remaining(order.lines[0]),'待核实')
assert.equal(vm.hasBaseline.value,true)
const beforeRetry=applyCalls;await vm.submit();assert.equal(applyCalls,beforeRetry)
await vm.openCase('old-b',vm.listContext(vm.cases.value.find(x=>x.afterSaleNo==='old-b')));assert.equal(vm.hasBaseline.value,true);assert.equal(vm.available(order.lines[0]),4)
listError=false
await vm.loadCases()
assert.equal(vm.canApply.value,true)
const base=sample('id')
for (const decision of [null, {...base.decision,version:'-1'}, {...base.decision,status:'UNKNOWN'}, {...base.decision,amountFen:NaN}, {...base.decision,actions:['TRACK']}]) assert.equal(logic.validCase({...base,decision},order.orderNo,order),false)
assert.equal(logic.validCase(base,order.orderNo,order),true)
const request={orderNo:order.orderNo,requestKey:'request-01',requestedRemedy:'REFUND_ONLY',reasonCode:'QUALITY',details:'',sealed:null,lines:[{lineId:'a',parcelId:null,boxes:1}]}
assert.equal(logic.matchesRequest(base,request),true)
assert.equal(logic.matchesRequest({...base,details:'other'},request),false)
assert.equal(logic.matchesRequest(base,{...request,lines:[{lineId:'b',parcelId:null,boxes:1}]}),false)
console.log('PASS: late results, exact request, refund consistency, refusal correction and pending recovery')

const buyer=await readFile(new URL('pages-cocoflash/buyer-api.js',root),'utf8')
const apiScript=buyer.replace(/^import .*$/gm,'').replace(/export /g,'')
let response
const api=new Function('catalogApiBase','localApiOrigin','scopedToken','isLocalApi','uni',apiScript+'\nreturn {call}')( 'http://localhost',()=> 'http://localhost',()=> 'token',()=>true,{
  getStorageSync:()=>'', request:({success})=>success(response)
})
response={statusCode:200,data:{code:422,msg:'拒绝'}}
await assert.rejects(api.call('/order/cocoflash/after-sales/apply','POST',{}),e=>e.afterSaleRefused===true)
await assert.rejects(api.call('/other','POST',{}),e=>!e.afterSaleRefused)
response={statusCode:500,data:{code:422,msg:'错误'}}
await assert.rejects(api.call('/order/cocoflash/after-sales/apply','POST',{}),e=>!e.afterSaleRefused)
console.log('PASS: only scoped HTTP 200 structured refusal allows correction')
