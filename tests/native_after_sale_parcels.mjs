import assert from 'node:assert/strict'
import {readFile} from 'node:fs/promises'
import * as logic from '../yshop-drink-uniapp-vue3/pages-cocoflash/after-sale-logic.mjs'
import {parseServerTime} from '../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs'

const src=await readFile(new URL('../yshop-drink-uniapp-vue3/components/cocoflash/AfterSale.vue',import.meta.url),'utf8')
const script=src.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
const item={lineId:'L',boxes:4,unitFen:1800}, no='order-1'
const parcel=(id,signed)=>({parcelId:id,signedAt:signed?1761000000000:null,lines:[{lineId:'L',boxes:2}]})
async function attempt({unsigned=false,role='RETAIL',reason=0,shipment,counts,remedy=0,seal=0}) {
  const posts=[],storage=new Map(),order={orderNo:no,paidAt:1760000000000,snapshot:{role},lines:[item]}
  const deps={...logic,parseServerTime,ref:x=>({value:x}),computed:f=>({get value(){return f()}}),watch:(f,cb)=>cb(),defineProps:()=>({order,shipment}),defineEmits:()=>()=>{},cartScope:()=> 'member',formatServerTime:()=>'',uni:{getStorageSync:k=>storage.get(k),setStorageSync:(k,v)=>storage.set(k,v),removeStorageSync:k=>storage.delete(k)},call:async(path,method,data)=>{if(path.includes('/overview?'))return {cases:[],canApply:true,remaining:[{lineId:'L',parcelId:'',boxes:4,selectable:role==='RETAIL'},...(shipment?.packages || []).filter(p=>p.signedAt || unsigned).map(p=>({lineId:'L',parcelId:p.parcelId,boxes:2,selectable:true,signatureRequired:!p.signedAt}))]};posts.push(data);throw Error('timeout')}}
  const vm=new Function(...Object.keys(deps),script+'\nreturn {submit,counts,reasonIndex,remedyIndex,sealIndex,error,pending}')(...Object.values(deps))
  await new Promise(r=>setImmediate(r));vm.counts.value=counts;vm.reasonIndex.value=reason;vm.remedyIndex.value=remedy;vm.sealIndex.value=seal
  await vm.submit();return {vm,posts,storage}
}
const incomplete={state:'PARTIAL',packages:[parcel('P1',true),parcel('P2',false)]}
let result=await attempt({shipment:incomplete,counts:{'L:':1}})
assert.equal(result.posts.length,1);assert.equal(result.posts[0].lines[0].parcelId,null)
result=await attempt({reason:3,shipment:incomplete,counts:{'L:':1}})
assert.equal(result.posts.length,1);assert.equal(result.posts[0].reasonCode,'MISSING')
result=await attempt({shipment:null,counts:{'L:':1}})
assert.equal(result.posts.length,1);assert.equal(result.posts[0].lines[0].parcelId,null)
result=await attempt({shipment:incomplete,counts:{'L:P2':1}})
assert.equal(result.posts.length,0)
result=await attempt({shipment:incomplete,counts:{'L:':1,'L:P1':1}})
assert.equal(result.posts.length,0);assert.match(result.vm.error.value,/不能同时选择/)
result=await attempt({reason:4,shipment:{state:'SIGNED',packages:[parcel('P1',true),parcel('P2',true)]},counts:{'L:':1}})
assert.equal(result.posts.length,1);assert.equal(result.posts[0].lines[0].parcelId,null)
result=await attempt({role:'WHOLESALE',shipment:incomplete,counts:{'L:':1}})
assert.equal(result.posts.length,0)
result=await attempt({role:'WHOLESALE',shipment:incomplete,counts:{'L:P1':1}})
assert.equal(result.posts.length,1);assert.equal(result.posts[0].lines[0].parcelId,'P1')
result=await attempt({reason:6,remedy:1,seal:1,shipment:incomplete,counts:{'L:P1':1}})
assert.equal(result.posts.length,1);assert.equal(result.posts[0].requestedRemedy,'RETURN_REFUND')
result=await attempt({shipment:incomplete,counts:{'L:P1':1}})
assert.equal(result.posts.length,1);assert.equal(result.posts[0].lines[0].parcelId,'P1')
result=await attempt({role:'WHOLESALE',reason:0,unsigned:true,shipment:incomplete,counts:{'L:P2':1}})
assert.equal(result.posts.length,1);assert.equal(result.posts[0].lines[0].parcelId,'P2');assert.ok(result.vm.pending.value)
await result.vm.submit();assert.equal(result.posts.length,2);assert.equal(result.posts[0].requestKey,result.posts[1].requestKey,'retry must retain original request key')
console.log('PASS: retail unassigned, explicit parcel, mixed selection, signature and buyer role safeguards')
