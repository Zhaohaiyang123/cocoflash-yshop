import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { cardInfo } from '../yshop-drink-uniapp-vue3/components/cocoflash/order-center.mjs'
import * as logic from '../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs'
import { specification } from '../yshop-drink-uniapp-vue3/pages-cocoflash/after-sale-logic.mjs'
const src=await readFile(new URL('../yshop-drink-uniapp-vue3/pages-cocoflash/order-detail.vue',import.meta.url),'utf8')
const script=src.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
const no='1234567890123456789', line={lineId:'line-1',skuId:3,boxes:1,displayName:'Sample',unitFen:1000}
let server={orderCreated:true,orderNo:no,state:'LOCK_UNKNOWN',canPay:false,lines:[line],snapshot:{totalFen:1000}}, calls=[], modalWork, savedRestore=null, applied=0, restoreReply='timeout', payMode='LOCAL_SIMULATOR', loadHook, showHook
let shipmentReply=()=>({orderNo:no,state:'UNKNOWN',orderedBoxes:1,shippedBoxes:null,outstandingBoxes:null,packages:[],incompleteReason:'待核实'})
const deps={watch:()=>{},onPullDownRefresh:()=>{},isLocalApi:()=>true,catalogApiBase:'http://127.0.0.1:48582/app-api',markShortages:()=>{},ref:v=>({value:v}),computed:f=>({get value(){return f()}}),onUnmounted:()=>{},onLoad:f=>{loadHook=f},onShow:f=>{showHook=f},token:()=>true,cartScope:()=> 'member-one',readIntent:()=>null,clearIntent:()=>{},retainCancelledIntent:()=>false,markSubmitted:()=>false,wasSubmitted:()=>false,wasRetained:()=>false,restoreCancelledOrder:()=>{applied++;return true},wasRestored:()=>false,readRestoreIntent:()=>savedRestore,writeRestoreIntent:(n,v)=>{savedRestore=structuredClone(v)},clearRestoreIntent:()=>{savedRestore=null},...logic,specification,money:n=>String(n),setInterval:()=>1,clearInterval:()=>{},uni:{setStorageSync(){},showToast:()=>{},switchTab:()=>{},showModal:o=>{modalWork=o.success({confirm:true})}}}
deps.call=async(path,method,data)=>{calls.push({path,data});if(path.includes('/center/detail?'))return {order:structuredClone(server),category:server.canPay?'PAY':'SHIP',payment:server.paidAt ? {amountFen:1000,paidAt:server.paidAt,transactionId:'fixture',channel:'LOCAL_SIMULATOR'} : null};if(path.includes('/detail?'))return structuredClone(server);if(path.endsWith('/cancel'))return {...server,state:'CANCELLED',canPay:false};if(path.includes('/shipment?'))return shipmentReply();if(path.endsWith('/payment/prepare'))return {orderNo:no,mode:payMode,amountFen:1000,requestId:'test-request',serverNow:1796918000000,paymentDeadline:1796918900000};if(path.endsWith('/payment/mock-confirm')){server={...server,state:'PAID',canPay:false,paidAt:1796918000000};return {}};if(path.endsWith('/payment/refresh'))return {};if(path.endsWith('/restore-cart')){if(restoreReply==='timeout')throw Error('network');if(restoreReply==='other')return {orderNo:no,code:'ALREADY_RESTORED',lines:[]};if(restoreReply==='mismatch')return {orderNo:no,code:'RESTORED',lines:[{...line,boxes:2}]};return {orderNo:no,code:'RESTORED',lines:[line]}};throw Error('unexpected request')}
deps.switchOrders=(api,scope,filter)=>api.switchTab({scope,filter})
const names=Object.keys(deps), make=new Function(...names,script+'\nreturn {load,cancel,restore,preparePayment,confirmPayment,refreshPayment,order,error,payment,restorePending,shipment,shipmentError,loadShipment,confirmDelivery,submitReview,headline,success,entry,action,checking,payable,receipt,editing,score,comment,centerError,shipmentChanged,allOrders,headlineTone,paymentTone,confirmationTone,reason,reasonTone,resultOpen}')
const vm=make(...Object.values(deps));loadHook({orderNo:no});await vm.load();await vm.preparePayment();assert.equal(calls.some(x=>x.path.endsWith('/payment/prepare')),false)
server={...server,state:'WAIT_PAY',canPay:true,paymentDeadline:'2099-01-01T12:00:00.000'};await vm.load();payMode='REAL';await vm.preparePayment();assert.equal(vm.payment.value,null)
payMode='LOCAL_SIMULATOR';const originalCall=deps.call;deps.call=async(path,...rest)=>path.endsWith('/payment/prepare')?{orderNo:no,mode:'LOCAL_SIMULATOR',requestId:'test-request'}:originalCall(path,...rest);const badChallenge=make(...names.map(n=>deps[n]));loadHook({orderNo:no});await badChallenge.load();await badChallenge.preparePayment();assert.equal(badChallenge.payment.value,null);deps.call=originalCall;await vm.preparePayment();assert.equal(vm.payment.value.mode,'LOCAL_SIMULATOR');vm.confirmPayment();await modalWork;const confirm=calls.find(x=>x.path.endsWith('/payment/mock-confirm'));assert.deepEqual(confirm.data,{orderNo:no,requestId:'test-request'});assert.equal(vm.order.value.state,'PAID')
server={...server,state:'WAIT_PAY',canPay:true,paidAt:null};await vm.load();vm.cancel();await modalWork;assert.equal(vm.order.value.state,'CANCELLED');await vm.restore();assert.ok(savedRestore?.restoreKey);assert.equal(applied,0);const first=savedRestore.restoreKey
restoreReply='success';await vm.restore();assert.equal(applied,1);assert.equal(savedRestore,null);assert.equal(calls.filter(x=>x.path.endsWith('/restore-cart')).at(-1).data.restoreKey,first)
console.log('PASS: unknown lock blocks payment, only local simulator, confirmed payment uses order/request only, cancel and same-key restore retry (5 groups)')

server={...server,state:'CANCELLED',canPay:false};const vm2=make(...names.map(n=>deps[n]));loadHook({orderNo:no});await vm2.load();restoreReply='mismatch';await vm2.restore();assert.equal(applied,1);assert.ok(savedRestore?.restoreKey);restoreReply='other';await vm2.restore();assert.equal(applied,1);assert.equal(savedRestore,null);assert.match(vm2.error.value,/其他设备/)
console.log('PASS: mismatching lines stay unresolved and another device restore is not repeated (2 groups)')

server={...server,state:'PAID',paidAt:1796918000000,canPay:false,lines:[{...line,boxes:3}]};const vm3=make(...names.map(n=>deps[n]));loadHook({orderNo:no});shipmentReply=()=>({orderNo:no,state:'PARTIAL',orderedBoxes:3,shippedBoxes:2,outstandingBoxes:1,packages:[{parcelId:'p1',trackingNo:'WAY-A',carrier:'Carrier',dispatchedAt:1796918000000,lines:[{lineId:'line-1',boxes:2}]}]});await vm3.load();assert.equal(vm3.shipment.value.outstandingBoxes,1);shipmentReply=()=>{throw Error('offline')};await vm3.loadShipment();assert.equal(vm3.shipment.value.packages.length,1);assert.match(vm3.shipmentError.value,/重试/);shipmentReply=()=>({orderNo:no,state:'SHIPPED',orderedBoxes:3,shippedBoxes:3,outstandingBoxes:0,packages:[{parcelId:'p1',trackingNo:'WAY-A',carrier:'Carrier',dispatchedAt:1796918000000,lines:[{lineId:'line-1',boxes:2}]},{parcelId:'p2',trackingNo:'WAY-B',carrier:'Carrier',dispatchedAt:1796918000000,lines:[{lineId:'line-1',boxes:1}]}]});await vm3.loadShipment();assert.deepEqual(vm3.shipment.value.packages.map(p=>p.trackingNo),['WAY-A','WAY-B']);assert.equal(vm3.shipment.value.outstandingBoxes,0);shipmentReply=()=>({orderNo:'wrong',state:'SHIPPED',packages:[]});await vm3.loadShipment();assert.equal(vm3.shipment.value.packages.length,2);assert.match(vm3.shipmentError.value,/重试/);console.log('PASS: partial, retry retains last, two parcels and wrong original (4 groups)')
const badPartial={orderNo:no,state:'SHIPPED',orderedBoxes:3,shippedBoxes:2,outstandingBoxes:1,packages:[]}
assert.equal(logic.validShipment(badPartial,server),false)
console.log('PASS: partial shipment cannot claim fully shipped')

const labelOnly={orderNo:no,state:'PARTIAL',orderedBoxes:3,shippedBoxes:2,outstandingBoxes:1,packages:[{parcelId:'label',trackingNo:'ASSIGNED',dispatchedAt:null,lines:[{lineId:'line-1',boxes:2}]}]}
assert.equal(logic.validShipment(labelOnly,server),false)
assert.equal(logic.orderStateText({state:'PAID_WAIT_WAREHOUSE'}),'已付款，仓库接单待核实')
assert.equal(logic.orderStateText({state:'PAID_WAIT_WAREHOUSE',handoffNo:'job',warehouseAcceptedAt:0}),'已付款，仓库接单待核实')
assert.equal(logic.orderStateText({state:'PAID_WAIT_WAREHOUSE',handoffNo:'job',warehouseAcceptedAt:1796918000000}),'已付款，仓库已接单')
console.log('PASS: preassigned labels and unproven warehouse acceptance stay unconfirmed')

assert.match(src,/v-if="shipment && \(provenShipment\(order,shipment\) \|\| !shipment.packages.length\)"/)
assert.match(src,/以下是之前核实的物流资料/)
shipmentReply=()=>({orderNo:no,state:'SHIPPED',orderedBoxes:3,shippedBoxes:3,outstandingBoxes:0,incompleteReason:'物流资料尚未核实，部分批号未提供；已核实包裹仍可查看',packages:[{parcelId:'bad',trackingNo:'',carrier:'Carrier',dispatchedAt:1796918000000,lines:[{lineId:'line-1',boxes:3}]}]})
await vm3.loadShipment();assert.deepEqual(vm3.shipment.value.packages.map(p=>p.trackingNo),['WAY-A','WAY-B']);assert.match(vm3.shipmentError.value,/上次确认/)
console.log('PASS: invalid lot-only reply retains and labels previous confirmed shipment')

assert.match(src,/v-if="customerReason\(line.reason\)"/);assert.doesNotMatch(src,/\{\{ line.reason \}\}/)
assert.match(src,/v-if="shipment && \(provenShipment\(order,shipment\) \|\| !shipment.packages.length\)"[\s\S]*shipmentIncompleteText\(shipment.incompleteReason\)/)
console.log('PASS: component filters line reason and gates shipment note on evidence')
assert.match(src,/v-if="showShipment\(order\) && !success"[\s\S]*?物流与包裹/, 'logistics rendering requires payment evidence')
assert.match(src,/v-if="showPaidDetails\(order\)"[\s\S]*?付款时间/)
assert.match(src,/实付金额[\s\S]*?receipt \? money\(receipt.amountFen\) : '待核实'/)
assert.match(src,/!showPaidDetails\(order\) && !closed \? '应付金额' : '订单金额'/)
const shipped=structuredClone(vm3.shipment.value)
const paid=structuredClone(server)
paid.snapshot={totalFen:3000}
const waiting={...paid,state:'WAIT_PAY',paidAt:null,canPay:true}
const receipt={amountFen:3000,channel:'LOCAL_SIMULATOR',paidAt:paid.paidAt,transactionId:'mock-trade'}
const version='e'.repeat(64)
const initial={order:paid,confirmationShipment:structuredClone(shipped),category:'RECEIVE',payment:receipt,shipmentVersion:version,canConfirm:true,canReview:false,review:null}
const received={...initial,confirmedAt:paid.paidAt+1000,canConfirm:false,canReview:true,category:'REVIEW'}
const reviewed={...received,canReview:false,review:{score:5,comment:'OK'},category:'DONE'}
console.log('RAW',JSON.stringify(initial))
let original=waiting, summary={order:waiting,category:'PAY'}, detailRead=()=>summary
let confirmRead=()=>received, reviewRead=()=>reviewed, payRead=()=>{throw Error('connection lost')}
let tabTarget,member='A', modal, log=[], packages=shipped
const storage=new Map()
const testDeps={
  ...deps,cartScope:()=>member,token:()=>member,
  uni:{switchTab:options=>{tabTarget=options},getStorageSync:k=>storage.get(k),setStorageSync:(k,v)=>storage.set(k,v),removeStorageSync:k=>storage.delete(k),showModal:o=>{modal=o}},
  call:async(path,method,data)=>{
    const name=path.slice('/order/cocoflash/'.length).split('?')[0]
    log.push({name,method,data})
    if(name==='detail')return original
    if(name==='center/detail')return detailRead()
    if(name==='shipment')return packages
    if(name==='payment/prepare')return {mode:'LOCAL_SIMULATOR',orderNo:no,requestId:'challenge',amountFen:3000,serverNow:1796918000000,paymentDeadline:1796918900000}
    if(name==='payment/mock-confirm')return payRead()
    if(name==='payment/refresh')return original
    if(name==='center/confirm')return confirmRead()
    if(name==='center/review')return reviewRead()
    throw Error('unexpected call '+path)
  }
}
const count=name=>log.filter(e=>e.name===name).length
const create=async()=>{const ui=make(...names.map(n=>testDeps[n]));loadHook({orderNo:no});await ui.load();return ui}
let ui=await create()
await ui.preparePayment()
ui.confirmPayment()
const sending=modal.success({confirm:true})
ui.confirmPayment()
await sending
assert.equal(ui.headline.value,'付款确认中')
assert.equal(ui.payable.value,false,'no second payment after a lost response')
assert.equal(ui.success.value,false)
ui=await create()
await ui.preparePayment()
assert.equal(count('payment/prepare'),1,'reopening does not authorize a second payment')
assert.equal(count('payment/mock-confirm'),1)
assert.equal(count('shipment'),0)
original={...paid,state:'PAYMENT_CHECK_PENDING'}
summary={...initial,order:original}
await ui.refreshPayment()
assert.equal(ui.headline.value,'付款确认中')
assert.equal(ui.success.value,false)
assert.equal(count('shipment'),0,'uncertain original never fetches shipments')
original=paid
summary={...initial,payment:{...receipt,amountFen:9999}}
await ui.refreshPayment()
assert.equal(ui.success.value,false,'mismatching receipt cannot show success')
summary=initial
await ui.load()
assert.equal(ui.success.value,true)
ui.allOrders()
assert.deepEqual(tabTarget,{scope:'A',filter:'ALL'})
assert.match(src,/switchOrders\(\{switchTab:options=>uni\.switchTab\(options\)\}/,'compile a direct UniApp tab call')
assert.equal(ui.receipt.value.transactionId,'mock-trade')
assert.equal(storage.size,0)
assert.deepEqual(log.slice(-3).map(e=>e.name),['detail','shipment','center/detail'])
console.log('PASS: ambiguous payment survives reopen, queries original, requires a matching receipt, no duplicate payment')
original=waiting
summary={order:waiting,category:'PAY'}
await ui.load()
await ui.loadShipment()
assert.equal(ui.shipment.value,null)
assert.equal(ui.shipmentError.value,'')
assert.equal(ui.receipt.value,null)
assert.equal(count('shipment'),2,'return to unpaid clears parcels and skips the request')

original=paid
summary=initial
packages={...shipped,packages:[{...shipped.packages[0],trackingNo:'WAY-OLD',lines:[{lineId:'line-1',boxes:3}]}]}
assert.equal(logic.provenShipment(paid,packages),true)
ui=await create()
assert.equal(ui.shipment.value.packages.length,1)
assert.equal(ui.action.value,'','one old parcel cannot confirm the newer two-parcel version')
assert.equal(ui.shipmentChanged.value,true)
modal=null
ui.confirmDelivery()
assert.equal(modal,null)
assert.equal(count('center/confirm'),0)
summary=received
await ui.load()
ui.editing.value=true
ui.score.value=5
await ui.submitReview()
assert.equal(count('center/review'),0,'a changed parcel set blocks rating too')
summary=initial
packages=shipped
await ui.load()
assert.equal(ui.shipmentChanged.value,false)
assert.equal(ui.action.value,'confirm')
ui.confirmDelivery()
assert.match(modal.content,/全部 2 个包裹，共 3 盒/)
await modal.success({confirm:false})
assert.equal(count('center/confirm'),0,'explicit acceptance required')
ui.confirmDelivery()
const oldModal=modal
await ui.loadShipment()
await oldModal.success({confirm:true})
assert.equal(count('center/confirm'),0,'old prompt no longer valid after a shipment refresh')
ui.confirmDelivery()
await Promise.all([modal.success({confirm:true}),modal.success({confirm:true})])
assert.equal(count('center/confirm'),1)
assert.deepEqual(log.at(-1),{name:'center/confirm',method:'POST',data:{orderNo:no,shipmentVersion:version}})
assert.equal(ui.action.value,'review')
ui.editing.value=true
for(const [score,comment] of [[0,''],[6,''],[4.5,''],[5,'x'.repeat(501)]]) {
  ui.score.value=score
  ui.comment.value=comment
  await ui.submitReview()
}
assert.equal(count('center/review'),0)
ui.score.value=5
ui.comment.value=' OK '
await Promise.all([ui.submitReview(),ui.submitReview()])
assert.deepEqual(log.at(-1),{name:'center/review',method:'POST',data:{orderNo:no,score:5,comment:'OK'}})
assert.equal(ui.action.value,'')
assert.equal(ui.entry.value.review.score,5)
assert.equal(count('center/review'),1)
console.log('PASS: explicit whole-order prompt, stale prompt blocked, single confirmation and rating with bounded fields')

summary=initial
await ui.load()
confirmRead=()=>{throw Error('lost confirmation')}
ui.confirmDelivery()
await modal.success({confirm:true})
assert.equal(ui.action.value,'')
assert.match(ui.centerError.value,/刷新原单/)
summary=received
await ui.load()
assert.equal(ui.action.value,'review')
ui.editing.value=true
ui.score.value=4
ui.comment.value='A private note'
let release
reviewRead=()=>new Promise(resolve=>{release=resolve})
const delayed=ui.submitReview()
member='B'
original=waiting
summary={order:waiting,category:'PAY'}
await ui.load()
release(reviewed)
await delayed
assert.equal(ui.entry.value.category,'PAY')
assert.equal(ui.comment.value,'')
assert.equal(ui.score.value,0)
assert.equal(ui.editing.value,false)
console.log('PASS: lost confirmation requires readback, account switch clears review and rejects late response')
summary={order:waiting,category:'CHECK',statusText:'付款确认中'}
await ui.load()
assert.equal(ui.checking.value,true,'center reports a payment being checked')
assert.equal(ui.payable.value,false)
original=paid
summary={...initial,order:{...paid,paidAt:null},payment:null,category:'CHECK'}
await ui.load()
assert.equal(ui.headline.value,'付款凭证待核实','legacy paidAt has no matching ledger')
assert.equal(ui.action.value,'')
assert.equal(ui.receipt.value,null)
console.log('PASS: center check and unmatched legacy payment do not offer payment or assert success')


// The center and original must agree before a paid message can be highlighted.
const handoff = '已付款，待安排发货'
const originalPaid = {...paid, state:'PAID_PENDING_HANDOFF', reason:handoff}
const paidRow = {order:originalPaid, category:'SHIP', statusText:handoff, payment:receipt}
console.log('RAW paid handoff', paidRow.category, paidRow.order.state, paidRow.statusText)
const display = (row, original = row.order) => {
  ui.resultOpen.value = false
  ui.order.value = original
  ui.entry.value = row
  return cardInfo(row)
}
const paidCard = display(paidRow)
assert.equal(ui.headline.value,handoff)
assert.equal(ui.headlineTone.value,'positive')
assert.equal(ui.paymentTone.value,'positive')
assert.equal(ui.reason.value,'','duplicate success must be hidden')
assert.equal(paidCard.statusTone,'positive')
assert.equal(paidCard.hint,'','do not repeat the positive status in a shared card')
assert.equal(paidCard.action,'订单详情')
assert.equal(cardInfo({...paidRow,order:{...originalPaid,reason:'已付款，等待原单交仓确认'}}).hint,'已付款，等待原单交仓确认')
ui.resultOpen.value = true
assert.equal(ui.success.value,true)
assert.equal(ui.reason.value,handoff)
assert.equal(ui.reasonTone.value,'positive')
assert.match(src,/class="headline" :class="headlineTone"/)
assert.match(src,/付款状态<\/text><text :class="paymentTone"/)
assert.match(src,/class="order-reason" :class="reasonTone \|\| 'warning'"/)
assert.match(src,/\.success \.headline,\.success \.intro,\.positive\{color:#147764\}/)
const cardSource = await readFile(new URL('../yshop-drink-uniapp-vue3/components/cocoflash/OrderCard.vue',import.meta.url),'utf8')
assert.match(cardSource,/class="status" :class="info.statusTone/)
assert.match(cardSource,/class="hint" :class="info.hintTone"/)
assert.match(cardSource,/\.positive \{color:#147764\}/)
for (const patch of [
  {payment:null}, {payment:{...receipt,amountFen:1}}, {payment:{...receipt,paidAt:receipt.paidAt+1}},
  {payment:{...receipt,transactionId:'-'}}, {payment:{...receipt,channel:'OTHER'}},
  {category:'CHECK'}, {order:{...originalPaid,canPay:true}},
  {order:{...originalPaid,state:'PAYMENT_CHECK_PENDING'}}, {order:{...originalPaid,state:'PAID_HOLD'}}
]) {
  const card = display({...paidRow,...patch})
  assert.notEqual(card.statusTone,'positive')
  assert.notEqual(card.hintTone,'positive')
  assert.equal(card.hint,'')
  assert.notEqual(ui.headlineTone.value,'positive')
  assert.notEqual(ui.paymentTone.value,'positive')
  assert.equal(ui.reason.value,'','unverified success must not be repeated')
}
for (const [original,center] of [
  [originalPaid,{...originalPaid,canPay:true}],
  [originalPaid,{...originalPaid,cancelRequested:true}],
  [{...originalPaid,cancelRequested:true},originalPaid]
]) {
  display({...paidRow,order:center},original)
  ui.resultOpen.value = true
  assert.equal(ui.success.value,false,'conflicting order flags must not show success')
  assert.equal(ui.headline.value,'付款凭证待核实')
  assert.notEqual(ui.paymentTone.value,'positive')
  assert.equal(ui.reason.value,'')
}
display(paidRow,{...originalPaid,orderNo:'555'})
assert.equal(ui.headline.value,'付款凭证待核实')
assert.equal(ui.reason.value,'')
for(const statusText of ['待发货','已付款，待核实','部分发货，物流待核实']) {
  const card = display({...paidRow,statusText})
  assert.notEqual(card.statusTone,'positive')
  assert.notEqual(card.hintTone,'positive')
  assert.notEqual(ui.headlineTone.value,'positive')
}
display({...paidRow,order:{...originalPaid,reason:'仓库接单结果异常，正在核实'}})
assert.equal(ui.reason.value,'仓库接单结果异常，正在核实')
assert.equal(ui.reasonTone.value,'','actual errors keep the warning fallback')
display({order:{...waiting,state:'PAYMENT_UNCERTAIN',reason:'正在确认付款'},category:'CHECK',statusText:'付款确认中'})
assert.equal(ui.reason.value,'','confirmation text is already present in the introduction')
assert.equal(ui.headlineTone.value,'neutral')
assert.equal(ui.paymentTone.value,'neutral')
assert.equal(display({...received,statusText:'待评价'}).hintTone,'positive')
assert.equal(ui.confirmationTone.value,'positive')
assert.notEqual(display({...received,confirmedAt:paid.paidAt-1}).hintTone,'positive')
assert.equal(display({...reviewed,statusText:'已评价'}).statusTone,'positive')
assert.equal(ui.headlineTone.value,'positive')
const refund = {...paid,state:'REFUNDED',refundState:'SUCCESS',inventoryReleaseState:'RELEASED'}
const refundRow = {order:refund,category:'CLOSED',payment:receipt,statusText:'已退款'}
assert.equal(display(refundRow).statusTone,'positive')
assert.equal(ui.headlineTone.value,'positive')
for (const patch of [{inventoryReleaseState:null},{refundState:'PENDING'}]) {
  assert.notEqual(display({...refundRow,order:{...refund,...patch}}).statusTone,'positive')
  assert.notEqual(ui.headlineTone.value,'positive')
}
console.log('PASS: paid handoff, confirmation and refund require matching evidence, pending messages stay neutral and errors visible')

// Pull refresh reuses read-only order loading, even during a payment check.
const manifest = JSON.parse(await readFile(new URL('../yshop-drink-uniapp-vue3/pages.json',import.meta.url),'utf8'))
assert.equal(manifest.pages.find(p=>p.path==='pages-cocoflash/order-detail').style.enablePullDownRefresh,true)
assert.doesNotMatch(src,/刷新订单状态/)
assert.match(src,/@tap="refreshPayment">刷新付款结果/)
assert.match(src,/@panel-change="afterSaleOpen = \$event"/)
assert.match(src,/:draft="afterSaleDraft" @save-draft="afterSaleDraft = \$event"/)
let pull, observePanel, dispose, finishRead, deferRead=false, failRead=false, stops=0, account='buyer'
const pulls=[]
const checkingOrder={...waiting,state:'PAYMENT_UNCERTAIN'}
let current=checkingOrder
const gestureDeps={
  ...deps, token:()=>account, cartScope:()=>account,
  uni:{stopPullDownRefresh(){stops++}},
  onPullDownRefresh:fn=>{pull=fn},
  onUnmounted:fn=>{dispose=fn},
  watch:(source,changed)=>{observePanel=()=>changed(source())},
  call:async(path,method='GET')=>{
    pulls.push({path,method})
    if(path.includes('/center/detail?'))return {order:current,category:'CHECK',statusText:'付款确认中'}
    if(path.includes('/shipment?'))return {orderNo:no,state:'NOT_SHIPPED',orderedBoxes:3,shippedBoxes:0,outstandingBoxes:3,packages:[]}
    if(!path.startsWith('/order/cocoflash/detail?'))throw Error('unexpected endpoint')
    if(failRead)throw Error('offline')
    if(deferRead){
      deferRead=false
      return new Promise(resolve=>{finishRead=resolve})
    }
    return current
  }
}
const gesture = new Function(...Object.keys(gestureDeps),script+'\nreturn {order,error,busy,shipmentLoading,afterSaleOpen,afterSaleDraft,payment,editing,comment,checking}')(...Object.values(gestureDeps))
loadHook({orderNo:no})
await showHook()
assert.equal(gesture.checking.value,true)
assert.equal(typeof pull,'function','platform pull handler missing')
pulls.length=0
deferRead=true
const firstPull=pull()
console.log('RAW pull read',pulls[0])
assert.equal(stops,0,'do not stop before the read completes')
await pull()
assert.equal(pulls.length,1,'duplicate pull started another read')
assert.equal(stops,1,'ignored pull must stop its spinner')
finishRead(current)
await firstPull
assert.equal(stops,2,'successful pull must stop its spinner')
assert.deepEqual(pulls.map(r=>r.path),['/order/cocoflash/detail?orderNo='+no,'/order/cocoflash/center/detail?orderNo='+no])
failRead=true
await pull()
assert.equal(gesture.error.value,'offline')
assert.equal(stops,3,'failed read must stop its spinner')
failRead=false
current=originalPaid
await pull()
assert.equal(gesture.order.value,current)
assert.equal(stops,4)
assert.deepEqual(pulls.slice(-3).map(r=>r.path.split('?')[0]),['/order/cocoflash/detail','/order/cocoflash/shipment','/order/cocoflash/center/detail'])
const loaded=pulls.length
for (const field of ['busy','shipmentLoading','payment','editing','afterSaleOpen']) {
  gesture[field].value=true
  gesture.comment.value='unfinished'
  const before=stops
  await pull()
  assert.equal(stops,before+1,field+' must stop its spinner')
  assert.equal(pulls.length,loaded,field+' must protect the current flow')
  assert.equal(gesture[field].value,true)
  assert.equal(gesture.comment.value,'unfinished')
  gesture[field].value=false
}
const draft={orderNo:no,details:'unfinished'}
gesture.afterSaleDraft.value=draft
failRead=true
await pull()
observePanel()
assert.equal(gesture.order.value,null)
assert.equal(gesture.afterSaleDraft.value,draft,'failed refresh lost the collapsed draft')
failRead=false
await pull()
observePanel()
assert.equal(gesture.order.value,current)
assert.equal(gesture.afterSaleDraft.value,draft,'retried order lost the collapsed draft')
gesture.afterSaleOpen.value=true
observePanel()
assert.equal(gesture.afterSaleOpen.value,true)
account=''
await pull()
observePanel()
assert.equal(gesture.afterSaleOpen.value,false,'unmounted panel must release its guard')
assert.equal(gesture.order.value,null)
assert.match(gesture.error.value,/登录/)
assert.equal(stops,12)
assert.equal(gesture.afterSaleDraft.value,null,'logout must forget the draft')
account='next'
current=waiting
await showHook()
await pull()
assert.equal(gesture.order.value,waiting)
assert.equal(stops,13)
gesture.afterSaleDraft.value=draft
loadHook({orderNo:'444'})
assert.equal(gesture.afterSaleDraft.value,null,'a different original must not inherit the draft')
gesture.afterSaleDraft.value=draft
dispose()
assert.equal(gesture.afterSaleDraft.value,null,'the page must release the draft on disposal')
assert.ok(pulls.every(r=>r.method==='GET'),'a pull must never initiate a payment, recovery or other POST')
console.log('PASS: single pull read, repeated pull blocked, spinner cleanup, retry, protected sheets, session change and read-only recovery')
