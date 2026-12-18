import assert from 'node:assert/strict'
import {readFile} from 'node:fs/promises'
import {availability,categoryTabs,selectedSku,money} from '../yshop-drink-uniapp-vue3/components/cocoflash/catalog-logic.mjs'
import {validShipment,stateText,orderStateText,canStartPayment,signatureText} from '../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs'
import {quoteMatchesSelection,noOrderResult} from '../yshop-drink-uniapp-vue3/pages-cocoflash/cart-logic.mjs'
const order={orderNo:'123',lines:[{lineId:'A',boxes:3},{lineId:'B',boxes:1}]}, time=1796918000000
const p1={parcelId:'parcel-a',trackingNo:'WAY-A',dispatchedAt:time,lines:[{lineId:'A',boxes:1,lot:null}]}
const p2={parcelId:'parcel-b',trackingNo:'WAY-B',dispatchedAt:time,lines:[{lineId:'B',boxes:1,lot:null}]}
const shipment={orderNo:'123',state:'PARTIAL',orderedBoxes:4,shippedBoxes:2,outstandingBoxes:2,packages:[p1,p2],incompleteReason:'批号待核实'}
assert.equal(validShipment(shipment,order),true,'missing lot must not erase proven dispatch')
assert.equal(signatureText(p1,shipment,''),'待核实')
assert.equal(validShipment({...shipment,state:'UNKNOWN',shippedBoxes:null,outstandingBoxes:null},order),true,'known parcels remain visible when later read is uncertain')
assert.equal(validShipment({...shipment,orderedBoxes:5,outstandingBoxes:3},order),false,'ordered total must agree with original lines')
assert.equal(validShipment({...shipment,state:'SHIPPED'},order),false,'outstanding boxes cannot be declared fully shipped')
assert.equal(validShipment({...shipment,packages:[{...p1,dispatchedAt:null},p2]},order),false,'preassigned label without dispatch is not a shipment')
assert.equal(validShipment({...shipment,packages:[p1,{...p2,trackingNo:'WAY-A'}]},order),false,'duplicate waybill must remain unresolved')
assert.equal(validShipment({...shipment,shippedBoxes:3,outstandingBoxes:1},order),false,'declared shipped boxes must match parcel lines')
assert.equal(validShipment({...shipment,state:'NOT_SHIPPED',shippedBoxes:0,outstandingBoxes:4},order),false,'actual parcels cannot be described as not shipped')
assert.equal(validShipment({...shipment,orderNo:'other'},order),false)
const detail=await readFile(new URL('../yshop-drink-uniapp-vue3/pages-cocoflash/order-detail.vue',import.meta.url),'utf8')
assert.match(detail,/item\.lot \|\| '待核实'/);assert.match(detail,/parcel\.trackingNo \|\| '运单待核实'/)
for(const state of ['LOCK_UNKNOWN','CANCEL_REQUESTED','CANCEL_PENDING_PAYMENT_CHECK','RELEASE_PENDING']){assert.match(stateText(state),/[\u3400-\u9fff]/);assert.equal(canStartPayment({state,canPay:true,paymentDeadline:time+1000},time),false)}
assert.equal(stateText('CANCELLED'),'已取消');assert.equal(stateText('UNRECOGNIZED'),'订单状态待核实')
assert.equal(orderStateText({state:'PAID_WAIT_WAREHOUSE',handoffNo:'W',warehouseAcceptedAt:null}),'已付款，仓库接单待核实')
assert.equal(availability({availableBoxes:null,priceFen:100,buyable:true}),'库存待查')
assert.equal(availability({availableBoxes:0,priceFen:100,buyable:true}),'缺货')
assert.equal(availability({availableBoxes:1,priceFen:null,buyable:false}),'价格待确认')
assert.equal(money(null),'价格待确认');assert.equal(categoryTabs([],[]).length,1);assert.equal(selectedSku({dimensions:[{key:'power'}],skus:[]},{}),null)
assert.equal(quoteMatchesSelection({lines:[{skuId:1,boxes:1}]},[{skuId:1,boxes:2}]),false)
assert.equal(noOrderResult({code:'NATIVE_ORDER_UNAVAILABLE'}),'');assert.equal(noOrderResult({code:'NATIVE_ORDER_UNAVAILABLE',orderCreated:false}),'unavailable')
console.log('PASS: two actual parcels with missing lots, incomplete sources, quantity and label conflicts, pending/cancel states, missing price, empty catalog and stale quote')
// Renewal labels come from the authenticated buyer result, with no role switch.
const accountSource=await readFile(new URL('../yshop-drink-uniapp-vue3/pages-cocoflash/account.vue',import.meta.url),'utf8')
const accountScript=accountSource.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
let effectiveState='EXPIRED', access='member-token'
const deps={ref:v=>({value:v}),onMounted:()=>{},onShow:()=>{},defineExpose:()=>{},catalogApiBase:'http://127.0.0.1:48582/app-api',isLocalApi:()=>true,localApiOrigin:()=> 'http://127.0.0.1:48582',token:()=>access,clearSession:()=>{access=''},login:()=>{},wechatLogin:()=>{},call:async p=>p.endsWith('/buyer')?{role:'RETAIL',state:effectiveState}:{state:effectiveState},uni:{}}
const account=new Function(...Object.keys(deps),accountScript+'\nreturn {refresh,summary,action,signed,identity}')(...Object.values(deps))
await account.refresh();assert.match(account.summary.value,/过期/);assert.equal(account.action.value,'申请续期')
effectiveState='NEEDS';await account.refresh();assert.match(account.summary.value,/补充/);assert.equal(account.action.value,'查看原因并补充')
effectiveState='APPROVED';await account.refresh();assert.equal(account.identity.value,'消费者');assert.match(account.summary.value,/通过/)
access='';await account.refresh();assert.equal(account.signed.value,false);assert.equal(account.summary.value,'')
console.log('PASS: member renewal, supplement, approval and signed-out summary')
