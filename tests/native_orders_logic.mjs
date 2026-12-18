import assert from 'node:assert/strict'
import {stateText,parseServerTime,formatServerTime,remainingSeconds,countdown,canStartPayment,canCancel,isOriginalOrder,signatureText,orderReason} from '../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs'
const valid={orderCreated:true,orderNo:'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',state:'WAIT_PAY',canPay:true,paymentDeadline:'2030-01-01T12:15:00.000'}
const now=Date.parse('2030-01-01T12:00:00+08:00')
assert.equal(remainingSeconds(valid.paymentDeadline,now),900);assert.equal(countdown(900),'15 分 00 秒');assert.equal(remainingSeconds(valid.paymentDeadline,now+901000),0)
assert.equal(canStartPayment(valid,now),true);for(const value of [{...valid,canPay:false},{...valid,state:'LOCK_UNKNOWN'},{...valid,paymentDeadline:null},{...valid,paymentDeadline:'bad'}])assert.equal(canStartPayment(value,now),false)
assert.equal(canStartPayment(valid,now+901000),false);assert.equal(canCancel({state:'CANCELLED'}),false);assert.equal(canCancel(valid),true)
assert.equal(isOriginalOrder(valid),true);assert.equal(isOriginalOrder({...valid,orderCreated:false}),false);assert.equal(isOriginalOrder({...valid,orderNo:'invented'}),false)
assert.notEqual(stateText('LOCK_UNKNOWN'),stateText('WAIT_PAY'));assert.equal(stateText('unexpected'),'订单状态待核实')
console.log('PASS: original order validation, deadline, unknown/expired payment and cancellation guards (4 groups)')

const actualDeadline=1796918059996;assert.equal(remainingSeconds(actualDeadline,actualDeadline-60000),60);assert.equal(canStartPayment({...valid,paymentDeadline:actualDeadline},actualDeadline-60000),true);assert.equal(parseServerTime(1796918059),null);assert.equal(canStartPayment({...valid,paymentDeadline:1796918059},now),false);assert.equal(parseServerTime('1796918059996'),null);assert.equal(parseServerTime('2026-02-30T12:00:00'),null);assert.match(formatServerTime(actualDeadline),/^2026-12-10 \d{2}:\d{2}:\d{2}$/);assert.equal(formatServerTime('bad'),'时间待核实');assert.equal(parseServerTime('2030-01-01T04:15:00Z'),parseServerTime('2030-01-01T12:15:00+08:00'))
console.log('PASS: real Unix-millisecond deadline, timezone strings and invalid seconds (1 group)')

assert.equal(stateText('QUALIFICATION_HOLD'),'已付款，资格待核实');assert.equal(stateText('PAID_WAIT_WAREHOUSE'),'已付款，仓库已接单');assert.equal(stateText('PAYMENT_REVIEW'),'付款结果待核实')

for(const no of ['1','1234567890123456788','1234567890123456789'])assert.equal(isOriginalOrder({...valid,orderNo:no}),true,`valid original ${no}`)
for(const no of ['0','01','12345678901234567890',1234567890123456789,'ABCDEF'])assert.equal(isOriginalOrder({...valid,orderNo:no}),false,`invalid original ${no}`)

for(const state of ['PAYMENT_CHECK_PENDING','PAYMENT_UNCERTAIN']){assert.equal(stateText(state),'付款结果待核实');assert.equal(canStartPayment({...valid,state},now),false)}

assert.equal(signatureText({pickedUpAt:1796918059996,signedAt:null},{state:'PARTIAL',incompleteReason:null},''),'尚未签收');assert.equal(signatureText({pickedUpAt:1796918059996,signedAt:null},{state:'PARTIAL',incompleteReason:'待查'},''),'待核实');assert.equal(signatureText({pickedUpAt:1796918059996,signedAt:null},{state:'PARTIAL'},'断网'),'待核实')

const reason='已付款，等待原单交仓确认', accepted={state:'PAID_WAIT_WAREHOUSE',handoffNo:'h1',warehouseAcceptedAt:1796918059996,reason};assert.equal(orderReason(accepted),'');for(const x of [{...accepted,warehouseAcceptedAt:null},{...accepted,handoffNo:null},{...accepted,state:'PAID_PENDING_HANDOFF'},{...accepted,state:'QUALIFICATION_HOLD'}])assert.equal(orderReason(x),reason);assert.equal(orderReason({...accepted,reason:'资格待核实'}),'资格待核实')

const original={orderCreated:true,orderNo:'1',state:'PAID_WAIT_WAREHOUSE',paidAt:1796918000000,handoffNo:'job',warehouseAcceptedAt:1796918000000,lines:[{lineId:'a',boxes:2},{lineId:'b',boxes:1}]}
const partial={orderNo:'1',state:'PARTIAL',orderedBoxes:3,shippedBoxes:2,outstandingBoxes:1,packages:[{parcelId:'p',trackingNo:'A',carrier:'Carrier',dispatchedAt:1796918000000,lines:[{lineId:'a',boxes:2}]}]}
const full={...partial,state:'SHIPPED',shippedBoxes:3,outstandingBoxes:0,packages:[...partial.packages,{parcelId:'q',trackingNo:'B',carrier:'Carrier',dispatchedAt:1796918000000,lines:[{lineId:'b',boxes:1}]}]}
const {detailStateText}=await import('../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs')
assert.equal(detailStateText(original,partial,false),'部分发货');assert.equal(detailStateText(original,full,false),'已发货')
for(const bad of [{...full,orderNo:'2'},{...full,incompleteReason:'待核实'},{...full,orderedBoxes:null},{...partial,packages:[{...partial.packages[0],trackingNo:''}]},{...full,packages:full.packages.map(p=>({...p,trackingNo:'A'}))},{...full,packages:full.packages.map(p=>({...p,dispatchedAt:null}))},{...full,packages:[{...full.packages[0],lines:[{lineId:'b',boxes:2}]},full.packages[1]]}]) assert.equal(detailStateText(original,bad,false),'已付款，仓库已接单')
assert.equal(detailStateText(original,full,true),'已付款，仓库已接单')
for(const state of ['WAIT_PAY','CANCELLED','REFUNDED','PAYMENT_REVIEW','REVIEW_ALLOWED']) assert.notEqual(detailStateText({...original,state},full,false),'已发货')
assert.equal(detailStateText({...original,paidAt:null},full,false),'已付款，仓库已接单');assert.equal(detailStateText({...original,lines:[]},full,false),'已付款，仓库已接单')
assert.equal(stateText('toString'),'订单状态待核实');assert.equal(stateText('REVIEW_ALLOWED'),'已付款，待交仓')
for(const reason of ['CANCELLED','UNEXPECTED_CODE','toString',''])assert.equal(orderReason({state:'CANCELLED',reason}),'')
assert.equal(orderReason({state:'CANCELLED',reason:'已取消'}),'')
assert.equal(orderReason({state:'CANCELLED',reason:'顾客取消订单'}),'顾客取消订单')
console.log('PASS: customer progress requires matching complete shipment and hides diagnostic reasons')

const {shipmentIncompleteText}=await import('../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs')
const success='已付款，原单交仓已确认'
assert.equal(orderReason({...accepted,reason:success}),'')
assert.equal(orderReason({...accepted,state:'PAID_PENDING_HANDOFF',reason:success}),success)
assert.equal(orderReason({...accepted,reason:'已付款，原单交仓待核实'}),'已付款，原单交仓待核实')
assert.equal(shipmentIncompleteText('物流资料尚未核实，部分批号未提供；已核实包裹仍可查看'),'部分批号待核实，已核实的包裹仍可查看。')
assert.equal(shipmentIncompleteText('仓库资料读取不完整，部分批号未提供；已核实包裹仍可查看'),'仓库资料读取不完整，部分批号未提供；已核实包裹仍可查看，请重试。')
assert.equal(shipmentIncompleteText('物流资料尚未核实'),'物流资料尚未核实，请重试。')
console.log('PASS: confirmed success hidden and exact lot note distinguished from other errors')

const {provenShipment}=await import('../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs')
assert.equal(provenShipment(original,full),true)
const first=full.packages[0]
for(const parcel of [{...first,dispatchedAt:original.paidAt-1},{...first,pickedUpAt:original.paidAt-1},{...first,signedAt:original.paidAt},{...first,trackingNo:''},{...first,carrier:''},{...first,pickedUpAt:original.paidAt,signedAt:original.paidAt-1}]) { const bad={...full,packages:[parcel,full.packages[1]],incompleteReason:'物流资料尚未核实，部分批号未提供；已核实包裹仍可查看'};assert.equal(provenShipment(original,bad),false);assert.notEqual(detailStateText(original,bad,false),'已发货') }
assert.equal(provenShipment(original,{...full,incompleteReason:'物流资料尚未核实，部分批号未提供；已核实包裹仍可查看'}),true)
assert.equal(orderReason({...accepted,handoffNo:null,reason:'仓库接单结果异常，正在核实'}),'仓库接单结果异常，正在核实')
console.log('PASS: dispatch chronology, tracking, carrier and warehouse warnings')

const {customerReason}=await import('../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs')
for(const reason of ['INTERNAL_CODE','toString','',null,undefined,123]) assert.equal(customerReason(reason),'')
assert.equal(customerReason(' 库存不足，请核实 '),'库存不足，请核实')
assert.equal(shipmentIncompleteText('INTERNAL_CODE'),'物流资料待核实，请重试。')
assert.equal(shipmentIncompleteText('仓库资料读取不完整'),'仓库资料读取不完整，请重试。')
console.log('PASS: line and shipment reasons hide bare codes and retain Chinese warnings')

for (const value of ['-', '  -  ', '0', ' NULL ', 'Undefined', 'NoNe', '']) for (const field of ['parcelId','trackingNo','carrier']) { const bad={...full,packages:[{...full.packages[0],[field]:value},full.packages[1]]}; assert.equal(provenShipment(original,bad),false,`${field}: ${value}`); assert.notEqual(detailStateText(original,bad,false),'已发货') }
assert.equal(provenShipment(original,{...full,packages:[{...full.packages[0],parcelId:' q '},full.packages[1]]}),false)
assert.equal(provenShipment(original,full),true)
console.log('PASS: parcel identifiers, tracking and carrier reject sentinel values')

const { earlierShipment } = await import('../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs')
for (const reason of ['仓作业或完整读取证据待核实', '本次运单资料有冲突，待核实', '本次运单资料有冲突，待核实：其他']) assert.equal(earlierShipment({packages:[{}],incompleteReason:reason}, false), true)
assert.equal(earlierShipment({packages:[{}],incompleteReason:'物流资料尚未核实，部分批号未提供；已核实包裹仍可查看'}, false), false)
assert.equal(earlierShipment({}, false), false)
assert.equal(earlierShipment({}, true), false)
assert.equal(earlierShipment({packages:[],incompleteReason:'仓作业或完整读取证据待核实'}, false), false)
assert.equal(earlierShipment({packages:[],incompleteReason:'仓作业或完整读取证据待核实'}, true), false)
assert.equal(earlierShipment({packages:[{}]}, true), true)
const {showShipment}=await import('../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs')
assert.equal(showShipment(original),true,'paid original shows logistics')
for (const state of ['WAIT_PAY','CANCELLED']) assert.equal(showShipment({...original,state}),false,`${state} hides stale logistics`)
for (const state of ['PAYMENT_CHECK_PENDING','PAYMENT_UNCERTAIN','PAYMENT_REVIEW']) assert.equal(showShipment({...original,state,paidAt:null}),false,`${state} without payment evidence hides logistics`)

for (const state of ['LOCK_PENDING','LOCK_UNKNOWN','WAIT_PAY','SHORTAGE','RELEASE_PENDING','CANCEL_REQUESTED','CANCEL_PENDING_PAYMENT_CHECK','CANCELLED','PAYMENT_CHECK_PENDING','PAYMENT_UNCERTAIN','PAYMENT_REVIEW','HISTORIC_REVIEW']) assert.equal(showShipment({...original,state}),false,`${state} hides logistics even with stale paidAt`)
for (const state of ['PAID','PAID_HOLD','REVIEW_ALLOWED','PAID_PENDING_HANDOFF','PAID_WAIT_WAREHOUSE','QUALIFICATION_HOLD','REFUND_PENDING','REFUNDED']) assert.equal(showShipment({...original,state}),true,`${state} retains paid logistics`)

const {showPaidDetails}=await import('../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs')
for (const state of ['SHIPPED','COMPLETED']) assert.equal(showShipment({...original,state}),true,`${state} retains logistics`)
for (const state of ['WAIT_PAY','PAYMENT_CHECK_PENDING','PAYMENT_UNCERTAIN','PAYMENT_REVIEW']) assert.equal(showPaidDetails({...original,state}),false,`${state} hides stale payment details`)
assert.equal(showPaidDetails(original),true)

for (const state of ['SHIPPED','COMPLETED']) assert.equal(provenShipment({...original,state},full),true,`${state} retains proven parcels`)

const {sameCenterOrder,paymentReceipt,deliveryAction,validReview}=await import('../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs')
const bought={...original,snapshot:{totalFen:8800},canPay:false}
const receipt={amountFen:8800,paidAt:original.paidAt,channel:'LOCAL_SIMULATOR',transactionId:'simulated-transaction'}
const entry={order:bought,payment:receipt,confirmationShipment:structuredClone(full),category:'RECEIVE',canConfirm:true,canReview:false,shipmentVersion:'a'.repeat(64)}
assert.equal(paymentReceipt(bought,entry),receipt)
for(const change of [{amountFen:8801},{amountFen:'8800'},{paidAt:bought.paidAt-1},{channel:'OTHER'},{transactionId:'-'},{transactionId:null,requestId:'request'}]){
  assert.equal(paymentReceipt(bought,{...entry,payment:{...receipt,...change}}),null,JSON.stringify(change))
}
for(const change of [{orderNo:'2'},{state:'WAIT_PAY'},{paidAt:null},{snapshot:{totalFen:8801}}]){
  const other={...entry,order:{...bought,...change}}
  assert.equal(sameCenterOrder(bought,other),false)
  assert.equal(paymentReceipt(bought,other),null)
  assert.equal(deliveryAction(bought,other,full),'')
}
assert.equal(deliveryAction(bought,entry,full),'confirm')
assert.equal(deliveryAction(bought,entry,partial),'','all packages required')
assert.equal(deliveryAction(bought,entry,{...full,incompleteReason:'本次运单资料有冲突，待核实'}),'')
const lotOnly={...full,incompleteReason:'物流资料尚未核实，部分批号未提供；已核实包裹仍可查看'}
assert.equal(deliveryAction(bought,{...entry,confirmationShipment:lotOnly},lotOnly),'confirm')
for(const change of [{canConfirm:false},{canReview:true},{category:'CHECK'},{shipmentVersion:null},{confirmedAt:original.paidAt},{review:{score:2}}]){
  assert.equal(deliveryAction(bought,{...entry,...change},full),'',JSON.stringify(change))
}
const eligible={...entry,category:'REVIEW',canConfirm:false,canReview:true,confirmedAt:original.paidAt+1000}
assert.equal(deliveryAction(bought,eligible,full),'review')
assert.equal(deliveryAction(bought,{...eligible,confirmedAt:null},full),'','confirmation evidence required')
assert.equal(deliveryAction(bought,{...eligible,review:{score:4}},full),'','cannot rate twice')
assert.equal(validReview(1,''),true)
assert.equal(validReview(5,'好'.repeat(500)),true)
assert.equal(validReview(1,'好'.repeat(501)),false)
console.log('PASS: original and payment match, complete parcels, explicit receipt before a single private rating')
assert.equal(validReview(5,'🌸'.repeat(500)),true)
assert.equal(validReview(5,'🌸'.repeat(501)),false)
assert.equal(validReview(5,'\ud800'),false)
assert.equal(deliveryAction(bought,{...entry,payment:null},full),'','no buyer action on an unverified receipt')
assert.equal(deliveryAction(bought,{...eligible,confirmedAt:original.paidAt-1},full),'','confirmation cannot predate payment')
assert.equal(deliveryAction(bought,{...entry,confirmationShipment:null},full),'','missing version-bound parcels')
assert.equal(deliveryAction(bought,entry,{...full,packages:[...full.packages].reverse()}),'confirm')
for(const change of [{parcelId:'other'},{trackingNo:'other'},{carrier:'other'},{dispatchedAt:first.dispatchedAt+1},
    {lines:[{lineId:'a',boxes:1}]},{lines:[{lineId:'b',boxes:2}]},{lines:[{lineId:'a',boxes:2,lot:'other'}]}]){
  const bound={...full,packages:[{...first,...change},full.packages[1]]}
  for(const row of [entry,eligible]){
    assert.equal(deliveryAction(bought,{...row,confirmationShipment:bound},full),'',JSON.stringify(change))
  }
}
console.log('PASS: version-bound parcel and line facts required for both buyer actions')
