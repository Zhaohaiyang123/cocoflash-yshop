import assert from 'node:assert/strict'
import {readFile} from 'node:fs/promises'
import * as logic from '../yshop-drink-uniapp-vue3/pages-cocoflash/after-sale-logic.mjs'
import {parseServerTime} from '../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs'

const src=await readFile(new URL('../yshop-drink-uniapp-vue3/components/cocoflash/AfterSale.vue',import.meta.url),'utf8')
const script=src.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
const order={orderNo:'order-1',paidAt:1760000000000,snapshot:{role:'RETAIL'},lines:[{lineId:'L',boxes:4,unitFen:1800}]}
const row=(id,extra={})=>({afterSaleNo:id,orderNo:order.orderNo,requestKey:'request-'+id,refundNo:'refund-'+id,remedy:'RETURN_REFUND',reasonCode:'QUALITY',details:'',sealed:null,state:'WAIT_RETURN',simulated:true,reservedFen:1800,approvedFen:1800,approvedRemedy:'RETURN_REFUND',refund:null,createdAt:1761000000000,updatedAt:1761000001000,trackingNo:'SAVED-'+id,decision:{version:'1',status:'AWAIT_RETURN',statusText:'待退货',refundText:'待核实',refundNo:'refund-'+id,amountFen:1800,reason:null,receiptEventId:null,actions:['CHECK','TRACK']},lines:[{lineId:'L',parcelId:'P',boxes:1,unitFen:1800}],...extra})
async function setup() {
  const records=new Map([['A',row('A')],['B',row('B')]]), requests=[]
  let scope='member-a',hook,release,holdRefresh=false,holdTracking=false
  const props={order:{...order},shipment:null}
  const deps={...logic,parseServerTime,ref:x=>({value:x}),computed:f=>({get value(){return f()}}),watch:(f,cb)=>{hook=cb;cb()},defineProps:()=>props,defineEmits:()=>()=>{},cartScope:()=>scope,formatServerTime:()=>'',uni:{getStorageSync:()=>null},call:async(path,method,data)=>{
    requests.push({path,data})
    if(path.includes('/overview?'))return {cases:[...records.values()],canApply:true,remaining:[{lineId:'L',parcelId:'',boxes:4,selectable:true}]}
    if(path.includes('/detail?'))return records.get(decodeURIComponent(path.split('=').at(-1)))
    if(path.endsWith('/refresh')){
      if(holdRefresh)return new Promise(r=>{release=r})
      return records.get(data.afterSaleNo)
    }
    if(path.endsWith('/tracking')){
      if(holdTracking)return new Promise(r=>{release=r})
      const updated={...records.get(data.afterSaleNo),trackingNo:data.trackingNo,updatedAt:1761000002000}
      records.set(data.afterSaleNo,updated);return updated
    }
    throw Error(path)
  }}
  const vm=new Function(...Object.keys(deps),script+'\nreturn {openCase,listContext,caseContext,setTracking,refreshCase,saveTracking,current,cases,tracking,trackingDirty}')(...Object.values(deps))
  await new Promise(r=>setImmediate(r))
  const open=async id=>vm.openCase(id,vm.listContext(vm.cases.value.find(x=>x.afterSaleNo===id)))
  return {vm,open,requests,records,hold:()=>{holdRefresh=true},holdSave:()=>{holdTracking=true},release:data=>release(data),scope:value=>{scope=value;hook()},rawScope:value=>{scope=value},changeOrder:value=>{props.order=value;hook()},rawOrder:value=>{props.order=value}}
}
let x=await setup();await x.open('A')
const oldA=x.vm.caseContext(x.vm.current.value)
await x.open('B');const activeB=x.vm.caseContext(x.vm.current.value)
x.vm.setTracking(oldA,'LATE-A')
assert.equal(x.vm.tracking.value,'SAVED-B')
x.vm.setTracking(activeB,'B-DRAFT');await x.vm.saveTracking(activeB)
assert.deepEqual(x.requests.findLast(r=>r.path.endsWith('/tracking')).data,{afterSaleNo:'B',trackingNo:'B-DRAFT'})
assert.equal(x.vm.tracking.value,'B-DRAFT');assert.equal(x.vm.trackingDirty.value,false)

x=await setup();await x.open('A')
x.vm.setTracking(x.vm.caseContext(x.vm.current.value),'UNSENT-A')
await x.open('B');await x.open('A')
assert.equal(x.vm.tracking.value,'UNSENT-A');assert.equal(x.vm.trackingDirty.value,true)

x=await setup();await x.open('A');const oldProgress=x.vm.caseContext(x.vm.current.value);await x.open('B')
let n=x.requests.length;await x.vm.refreshCase(oldProgress);assert.equal(x.requests.length,n)
await x.open('A');n=x.requests.length;x.vm.setTracking(oldProgress,'OLD');await x.vm.refreshCase(oldProgress);await x.vm.saveTracking(oldProgress)
assert.equal(x.requests.length,n);assert.equal(x.vm.tracking.value,'SAVED-A')

x=await setup();await x.open('A');let active=x.vm.caseContext(x.vm.current.value)
x.vm.setTracking(active,'DRAFT-A');await x.vm.refreshCase(active)
assert.equal(x.vm.tracking.value,'DRAFT-A');assert.equal(x.vm.trackingDirty.value,true)
x=await setup();await x.open('A');active=x.vm.caseContext(x.vm.current.value);x.hold()
const reading=x.vm.refreshCase(active);x.vm.setTracking(active,'TYPED-DURING');x.release(row('A'));await reading
assert.equal(x.vm.tracking.value,'TYPED-DURING');assert.equal(x.vm.trackingDirty.value,true)
x.vm.setTracking(active,'QUEUED-AFTER-RESPONSE')
assert.equal(x.vm.tracking.value,'QUEUED-AFTER-RESPONSE');assert.equal(x.vm.trackingDirty.value,true)
x=await setup();await x.open('A');active=x.vm.caseContext(x.vm.current.value)
x.vm.setTracking(active,'');await x.vm.refreshCase(active)
assert.equal(x.vm.tracking.value,'');assert.equal(x.vm.trackingDirty.value,true)
x=await setup();await x.open('A');active=x.vm.caseContext(x.vm.current.value)
x.vm.setTracking(active,'SAVED-A');x.records.set('A',row('A',{trackingNo:'SERVER-NEW',updatedAt:1761000002000}));await x.vm.refreshCase(active)
assert.equal(x.vm.tracking.value,'SAVED-A');assert.equal(x.vm.trackingDirty.value,true)
x=await setup();await x.open('A');active=x.vm.caseContext(x.vm.current.value)
x.records.set('A',row('A',{trackingNo:'SERVER-NEW',updatedAt:1761000002000}));await x.vm.refreshCase(active)
assert.equal(x.vm.tracking.value,'SERVER-NEW');assert.equal(x.vm.trackingDirty.value,false)

x=await setup();await x.open('A');active=x.vm.caseContext(x.vm.current.value);x.vm.setTracking(active,'FIRST');x.holdSave()
const saving=x.vm.saveTracking(active);x.vm.setTracking(active,'LATER');x.release(row('A',{trackingNo:'FIRST',updatedAt:1761000002000}));await saving
assert.equal(x.vm.tracking.value,'LATER');assert.equal(x.vm.trackingDirty.value,true)
for(const operation of ['refresh','tracking']) {
  x=await setup();await x.open('A');active=x.vm.caseContext(x.vm.current.value)
  if(operation==='refresh')x.hold();else {x.vm.setTracking(active,'A-DRAFT');x.holdSave()}
  const late=operation==='refresh' ? x.vm.refreshCase(active) : x.vm.saveTracking(active)
  await x.open('B');const before=x.requests.length
  x.release(operation==='refresh' ? row('A') : row('A',{trackingNo:'A-DRAFT',updatedAt:1761000002000}))
  await late;assert.equal(x.vm.current.value.afterSaleNo,'B');assert.equal(x.vm.tracking.value,'SAVED-B');assert.equal(x.requests.length,before)
}
for(const change of ['member','order']) {
  x=await setup();await x.open('A');active=x.vm.caseContext(x.vm.current.value)
  if(change==='member')x.rawScope('member-b');else x.rawOrder({...order,orderNo:'order-2'})
  n=x.requests.length;x.vm.setTracking(active,'OLD');await x.vm.refreshCase(active);await x.vm.saveTracking(active)
  assert.equal(x.requests.length,n);assert.equal(x.vm.tracking.value,'SAVED-A')
}
for(const change of ['member','order','reload']) {
  x=await setup();await x.open('A');active=x.vm.caseContext(x.vm.current.value)
  const oldList=x.vm.listContext(x.vm.cases.value.find(item=>item.afterSaleNo==='A'))
  if(change==='member')x.scope('member-b')
  if(change==='order')x.changeOrder({...order,orderNo:'order-2'})
  if(change==='reload')x.scope('member-a')
  n=x.requests.length;x.vm.setTracking(active,'OLD');await x.vm.refreshCase(active);await x.vm.saveTracking(active);await x.vm.openCase('A',oldList)
  assert.equal(x.requests.length,n);assert.equal(x.vm.current.value,null)
}
x=await setup();await x.open('A');n=x.requests.length
x.vm.setTracking(null,'BAD');await x.vm.refreshCase(null);await x.vm.saveTracking(null);await x.vm.openCase('A',null)
const malformed={...x.vm.caseContext(x.vm.current.value),item:{afterSaleNo:'A'}}
x.vm.setTracking(malformed,'BAD');await x.vm.refreshCase(malformed);await x.vm.saveTracking(malformed)
assert.equal(x.requests.length,n);assert.equal(x.vm.tracking.value,'SAVED-A')
assert.match(src,/setTracking\(active,\$event\.detail\.value\)/)
assert.match(src,/refreshCase\(active\)/)
console.log('PASS: scoped input, progress and save callbacks, unsaved drafts, switching and reload')
