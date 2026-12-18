import assert from 'node:assert/strict'
import {readFile} from 'node:fs/promises'
import * as logic from '../yshop-drink-uniapp-vue3/pages-cocoflash/after-sale-logic.mjs'
import {parseServerTime} from '../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs'

const src=await readFile(new URL('../yshop-drink-uniapp-vue3/components/cocoflash/AfterSale.vue',import.meta.url),'utf8')
const script=src.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
const order={orderNo:'order-1',paidAt:1760000000000,snapshot:{role:'RETAIL'},lines:[{lineId:'L',boxes:4,unitFen:1800}]}
const row=(id,extra={})=>({afterSaleNo:id,orderNo:order.orderNo,requestKey:'request-'+id,refundNo:'refund-'+id,remedy:'RETURN_REFUND',reasonCode:'QUALITY',details:'',sealed:null,state:'WAIT_RETURN',simulated:true,reservedFen:1800,approvedFen:1800,approvedRemedy:'RETURN_REFUND',refund:null,createdAt:1761000000000,updatedAt:1761000001000,trackingNo:'OLD',decision:{version:'1',status:'AWAIT_RETURN',statusText:'待退货',refundText:'待核实',refundNo:'refund-'+id,amountFen:1800,reason:null,receiptEventId:null,actions:['CHECK','TRACK']},lines:[{lineId:'L',parcelId:'P',boxes:1,unitFen:1800}],...extra})
const settled=(id,extra={})=>row(id,{state:'REFUNDED',refund:{state:'SUCCESS',amountFen:1800,simulated:true},...extra})
async function setup(initial, shipment=null) {
  let list=initial, details=new Map(initial.map(x=>[x.afterSaleNo,x])), fault='', applyPromise, request
  const requests=[], storage=new Map(), props={order,shipment}
  const deps={...logic,parseServerTime,ref:x=>({value:x}),computed:f=>({get value(){return f()}}),watch:(f,cb)=>cb(),defineProps:()=>props,defineEmits:()=>()=>{},cartScope:()=> 'member',formatServerTime:()=>'',uni:{getStorageSync:k=>storage.get(k),setStorageSync:(k,v)=>storage.set(k,v),removeStorageSync:k=>storage.delete(k)},call:async(path,method,data)=>{
    requests.push({path,data})
    if (path.includes('/overview?')) {if(fault==='list')throw Error('offline');return {cases:list,canApply:true,remaining:[{lineId:'L',parcelId:'',boxes:4,selectable:true},{lineId:'L',parcelId:'P',boxes:1,selectable:true}]}}
    if (path.includes('/detail?')) {if(fault==='detail')throw Error('offline');return details.get(decodeURIComponent(path.split('=').at(-1)))}
    if (path.endsWith('/refresh')) return details.get(data.afterSaleNo)
    if (path.endsWith('/tracking')) return {...details.get(data.afterSaleNo),trackingNo:data.trackingNo}
    if (path.endsWith('/apply')) {request=data;return new Promise(resolve=>{applyPromise=resolve})}
    throw Error(path)
  }}
  const vm=new Function(...Object.keys(deps),script+'\nreturn {loadCases,openCase,refreshCase,saveTracking,caseContext,listContext,setTracking,trackingDirty,submit,counts,current,cases,remaining,available,hasBaseline,ledgerUncertain,canApply,tracking,detailFresh,error,pending}')(...Object.values(deps))
  await new Promise(r=>setImmediate(r))
  return {vm,requests,storage,setList:x=>list=x,setDetail:(id,x)=>details.set(id,x),setFault:x=>fault=x,getRequest:()=>request,reply:x=>applyPromise(x)}
}
for (const patch of [
  {version:''}, {version:'01'}, {version:'-1'}, {version:1}, {status:'UNKNOWN'},
  {amountFen:-1}, {amountFen:1.5}, {actions:['TRACK']}, {status:'VERIFY',actions:['CHECK','TRACK']},
  {statusText:null}, {refundText:null}, {receiptEventId:undefined}
]) {
  const item=row('invalid'); item.decision={...item.decision,...patch}
  assert.equal(logic.validCase(item,order.orderNo,order),false,JSON.stringify(patch))
}
const original=row('identity')
assert.equal(logic.validCase(original,order.orderNo,order),true)
assert.equal(logic.validCase({...original,decision:{...original.decision,version:'2',refundNo:'foreign'}},order.orderNo,order),false)
let identity=await setup([original]);await identity.vm.openCase('identity',identity.vm.listContext(identity.vm.cases.value[0]))
identity.setList([{...original,decision:{...original.decision,version:'2',refundNo:null}}]);await identity.vm.loadCases()
assert.equal(identity.vm.current.value.decision.refundNo,'refund-identity');assert.equal(identity.vm.detailFresh.value,false);assert.equal(identity.vm.canApply.value,false)
identity.setList([{...original,decision:{...original.decision,version:'2',statusText:'更新'}}]);await identity.vm.loadCases()
assert.equal(identity.vm.current.value.decision.statusText,'更新');assert.equal(identity.vm.cases.value[0].decision.statusText,'更新')
let x=await setup([row('A'),row('B')])
assert.equal(x.vm.remaining(order.lines[0]),'4 盒')
await x.vm.openCase('A',x.vm.listContext(x.vm.cases.value[0]))
const old=x.vm.caseContext(x.vm.current.value)
await x.vm.openCase('B',x.vm.listContext(x.vm.cases.value[1]))
const before=x.requests.length;await x.vm.saveTracking(old);assert.equal(x.requests.length,before)
x.setFault('list');await x.vm.loadCases();assert.equal(x.vm.canApply.value,false);assert.equal(x.vm.detailFresh.value,false)
assert.match(src,/current\.decision\.statusText/)
assert.match(src,/current\.decision\.refundText/)
// Staff's ordinary reply and a blocking warning are distinct server fields.
const freshDetails=src.match(/<template v-if="detailFresh">([\s\S]*?)<\/template><text>{{ current.simulated/)[1]
assert.match(freshDetails,/审核说明：{{ current\.decisionReason }}/)
assert.match(freshDetails,/待核实：{{ current\.decision\.reason }}/)
assert.ok(freshDetails.indexOf('current.decisionReason') < freshDetails.indexOf('current.decision.reason'))

console.log('PASS: decision validation, server quantities, stale selection and unavailable overview')
