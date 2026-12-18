import assert from 'node:assert/strict'
import { pathToFileURL } from 'node:url'
const moduleUrl=process.env.STAFF_SHIPMENT_MODULE ? pathToFileURL(process.env.STAFF_SHIPMENT_MODULE).href : new URL('../yshop-drink-vue3/src/views/mall/order/cocoflash/desk/shipment.mjs', import.meta.url).href
const { createShipmentRefresh, shipmentFailureMessage } = await import(moduleUrl)
import { deskRequestError } from '../yshop-drink-vue3/src/config/axios/staffDeskFeedback.mjs'
const prior={orderNo:'A',packages:[{trackingNo:'SAVED'}]}
let current='A', view=prior, state='idle', message=''
const make=(fetchResult)=>createShipmentRefresh({current:()=>current,fetchResult,apply:v=>{view=v},status:(s,m)=>{state=s;message=m||''}})
const cases=[
  [deskRequestError(403,'secret supplier text'),/权限/],
  [deskRequestError(0,'secret supplier text'),/网络连接失败/],
  [deskRequestError(500,'secret supplier text'),/暂时不可用/],
  [new Error('secret supplier text'),/^$/]
]
for(const [error,expected] of cases){
  state='idle';message='';view=prior
  const refresh=make(async()=>{throw error})
  await refresh.refresh('A')
  assert.equal(state,'error','current read failure must remain visible')
  assert.match(message,expected,'current failure must use the correct safe message')
  assert.equal(view,prior,'failed read must retain the previous parcels')
  assert.ok(!message.includes('secret'),'supplier text must not appear')
}
assert.match(shipmentFailureMessage({code:403}),/权限/)
assert.match(shipmentFailureMessage({code:'ERR_BAD_REQUEST',response:{status:403}}),/权限/)
assert.match(shipmentFailureMessage({code:0}),/网络/)
assert.match(shipmentFailureMessage({code:500}),/暂时不可用/)
let reject
const refresh=make(()=>new Promise((_,r)=>{reject=r}))
const old=refresh.refresh('A');refresh.invalidate();current='B';view={orderNo:'B'};state='ready';message='B message'
reject(deskRequestError(403,'secret'));await old
assert.equal(view.orderNo,'B','late failure must not replace another original')
assert.equal(state,'ready','late failure must not change current status')
assert.equal(message,'B message','late failure must not display a permission notice')
current='A';state='idle';message='';const same=refresh.refresh('A');refresh.invalidate();state='ready';message='new A'
reject(deskRequestError(0,'secret'));await same
assert.equal(state,'ready','closing and reopening same order must invalidate the earlier request')
assert.equal(message,'new A','old same-order network error must remain silent')
const success=make(async()=>({orderNo:'A',packages:[]}));await success.refresh('A')
assert.equal(state,'ready','successful refresh remains usable');assert.equal(message,'','success clears old feedback')
console.log('staff shipment feedback controls passed')
