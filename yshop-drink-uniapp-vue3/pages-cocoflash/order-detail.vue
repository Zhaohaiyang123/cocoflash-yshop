<template>
  <view class="page">
    <view class="titlebar">
      <button class="back" @tap="back">‹ 我的订单</button>
      <text>{{ success ? '付款结果' : '订单详情' }}</text>
    </view>
    <view class="body">
      <view v-if="error" class="warning">{{ error }} <text class="link" @tap="load">重试</text></view>
      <view v-if="loading && !order" class="card">正在读取原订单…</view>
      <template v-if="order">
        <view class="hero" :class="{ success }">
          <view class="hero-icon"><OrderIcon :name="icon" :color="success ? '#fff' : '#6745d9'" :size="25" /></view>
          <view class="intro">
            <text class="headline" :class="headlineTone">{{ headline }}</text>
            <text v-if="success">本机模拟支付，未真实扣款。</text>
            <text v-else-if="checking">正在确认付款，请勿重复支付。</text>
            <text v-else-if="order.state === 'WAIT_PAY' && order.paymentDeadline">剩余 {{ countdown(remaining) }}</text>
            <text v-else-if="action === 'confirm'">共 {{ shipment.packages.length }} 个包裹，请收齐后再确认。</text>
            <text v-else-if="action === 'review'" :class="confirmationTone">你已确认收货，可以评价这笔订单了。</text>
            <text v-else-if="entry?.review" :class="confirmationTone">已评价，感谢你的反馈。</text>
            <text v-else-if="receipt">本机模拟支付，未真实扣款。</text>
          </view>
        </view>
        <view v-if="reason" class="order-reason" :class="reasonTone || 'warning'">{{ reason }}</view>
        <view v-if="cartRetained" class="warning">购物车在提交期间发生变化，已保留当前选货，请核对。</view>
        <view v-if="centerError" class="warning">{{ centerError }} <text class="link" @tap="load">刷新原单</text></view>

        <view v-if="shipmentChanged && !success" class="warning">包裹资料已变化，请刷新后重新核对。<text class="link" @tap="load">刷新原单</text></view>
        <view v-if="showShipment(order) && !success" class="card">
          <view class="row"><text class="section">物流与包裹</text><button class="link" :disabled="locked" @tap="loadShipment">{{ shipmentLoading ? '读取中…' : '重试物流' }}</button></view>
          <text v-if="shipmentError" class="warning">{{ shipmentError }}</text>
          <template v-if="shipment && (provenShipment(order,shipment) || !shipment.packages.length)">
            <text v-if="earlierShipment(shipment, shipmentError || shipmentLoading || loading)" class="hint">以下是之前核实的物流资料。</text>
            <text>{{ shipmentState(shipment.state) }} · 已发 {{ shipment.shippedBoxes == null ? '待核实' : shipment.shippedBoxes + ' 盒' }} · 剩余 {{ shipment.outstandingBoxes == null ? '待核实' : shipment.outstandingBoxes + ' 盒' }}</text>
            <text v-if="shipment.incompleteReason" class="warning">{{ shipmentIncompleteText(shipment.incompleteReason) }}</text>
            <text v-if="!shipment.packages.length" class="hint">{{ shipment.state === 'NOT_SHIPPED' ? '仓库尚未确认实际发货，打印面单不代表发货。' : '暂无已确认的实际发货包裹。' }}</text>
            <view v-for="(parcel, n) in shipment.packages" :key="parcel.parcelId" class="parcel">
              <view class="row"><text class="section">包裹 {{ n + 1 }} · {{ parcel.carrier || '承运商待核实' }}</text><text class="tag">已发货</text></view>
              <view class="note"><text v-for="(item,index) in parcel.lines" :key="index">{{ parcelLineName(item.lineId) }} × {{ item.boxes }} 盒 · 生产批号 {{ item.lot || '待核实' }}</text></view>
              <view class="fact"><text>运单号</text><view><text selectable>{{ parcel.trackingNo || '运单待核实' }}</text><text v-if="parcel.trackingNo" class="link" @tap="copy(parcel.trackingNo)">复制</text></view></view>
              <view class="fact"><text>实际发货</text><text>{{ formatServerTime(parcel.dispatchedAt) }}</text></view>
              <view class="fact"><text>揽收</text><text>{{ parcel.pickedUpAt == null ? '待核实' : formatServerTime(parcel.pickedUpAt) }}</text></view>
              <view class="fact"><text>签收</text><text>{{ signatureText(parcel,shipment,shipmentError) }}</text></view>
            </view>
          </template>
          <text v-else class="hint">物流待核实</text>
        </view>

        <view v-if="entry?.confirmedAt && !success" class="card">
          <view class="row"><text class="section" :class="confirmationTone">已确认收货</text><text class="hint">{{ formatServerTime(entry.confirmedAt) }}</text></view>
          <template v-if="entry.review">
            <text class="tag">我的评价 · {{ entry.review.score }} 星</text>
            <text v-if="entry.review.comment">{{ entry.review.comment }}</text>
          </template>
        </view>
        <view v-if="address && !success" class="card">
          <view class="heading"><OrderIcon name="pin" :size="19" /><text class="section">{{ address.realName }}</text>{{ address.phone }}</view>
          <text class="address">{{ address.address }} {{ address.detail }}</text>
        </view>
        <view class="card">
          <view class="heading"><OrderIcon name="bolt" :size="17" /><text class="section">可可闪电官方店</text></view>
          <view v-for="line in order.lines || []" :key="line.lineId">
            <OrderItem :line="line" />
            <text v-if="customerReason(line.reason)" class="warning">{{ customerReason(line.reason) }}</text>
          </view>
          <view v-for="shortage in order.shortages || []" :key="shortage.skuId" class="warning">{{ shortageName(shortage.skuId) }}：缺 {{ shortage.missingBoxes }} 盒</view>
          <view class="fact rule"><text>商品金额{{ boxes ? '（共 ' + boxes + ' 盒）' : '' }}</text><text>{{ money(order.snapshot?.goodsFen) }}</text></view>
          <view class="fact"><text>运费</text><text>{{ money(order.snapshot?.freightFen) }}</text></view>
          <view class="fact"><text>{{ !showPaidDetails(order) && !closed ? '应付金额' : '订单金额' }}</text><text :class="{ price: !receipt }">{{ money(order.snapshot?.totalFen) }}</text></view>
          <view v-if="showPaidDetails(order)" class="fact"><text>实付金额</text><text class="price">{{ receipt ? money(receipt.amountFen) : '待核实' }}</text></view>
        </view>

        <view class="card">
          <text class="section">{{ showPaidDetails(order) ? '付款凭证' : '订单信息' }}</text>
          <view class="fact"><text>订单号</text><view><text selectable>{{ order.orderNo }}</text><text class="link" @tap="copy(order.orderNo)">复制</text></view></view>
          <view class="fact"><text>下单时间</text><text>{{ formatServerTime(entry?.createdAt) }}</text></view>
          <view v-if="order.paymentDeadline && !success" class="fact"><text>原付款截止</text><text>{{ formatServerTime(order.paymentDeadline) }}</text></view>
          <view v-if="!closed || receipt" class="fact"><text>付款方式</text><text>{{ receipt || (local && !showPaidDetails(order)) ? '本机模拟支付' : '暂未获取' }}</text></view>
          <view class="fact"><text>付款状态</text><text :class="paymentTone">{{ paymentStatus }}</text></view>
          <template v-if="showPaidDetails(order)">
            <view class="fact"><text>付款时间</text><text>{{ receipt ? formatServerTime(receipt.paidAt) : '暂未获取' }}</text></view>
            <view class="fact"><text>{{ receipt ? '模拟支付单号' : '支付单号' }}</text><view><text selectable>{{ receipt ? receipt.transactionId : '暂未获取' }}</text><text v-if="receipt" class="link" @tap="copy(receipt.transactionId)">复制</text></view></view>
            <text class="note">{{ receipt ? '本机模拟支付，不会真实收款。' : '付款凭证待核实，请稍后刷新原单。' }}</text>
          </template>
          <view v-if="order.refundAt != null" class="fact"><text>退款时间</text><text>{{ formatServerTime(order.refundAt) }}</text></view>
        </view>
        <view v-if="address && success" class="card">
          <view class="heading"><OrderIcon name="pin" :size="19" /><text class="section">{{ address.realName }}</text>{{ address.phone }}</view>
          <text class="address">{{ address.address }} {{ address.detail }}</text>
        </view>
        <template v-if="!success">
          <AfterSale v-if="showPaidDetails(order)" :order="order" :shipment="shipment"
            :draft="afterSaleDraft" @save-draft="afterSaleDraft = $event"
            @session-change="load" @panel-change="afterSaleOpen = $event" />
          <view v-if="order.retailLensConsent" class="card">
            <text class="section">下单时确认的镜片提醒</text><text>{{ order.retailLensConsent.text }}</text>
            <text class="hint">版本 {{ order.retailLensConsent.version }} · 确认时间 {{ formatServerTime(order.retailLensConsent.acceptedAt) }}</text>
          </view>
          <view v-if="closed" class="card">
            <button v-if="order.state !== 'SHORTAGE'" class="pill" :disabled="restored || locked" @tap="restore">{{ restored ? '已处理放回购物车' : restorePending ? '继续确认放回购物车' : '将选货放回购物车' }}</button>
            <button class="pill primary" @tap="continueShopping">继续选购</button>
          </view>
        </template>
      </template>
    </view>
    <view v-if="order && (success || checking || canCancel(order) || action)" class="footer">
      <template v-if="success">
        <button class="pill" @tap="allOrders">全部订单</button>
        <button class="pill primary" @tap="resultOpen=false">查看订单详情</button>
      </template>
      <template v-else-if="checking">
        <button class="pill" @tap="back">返回订单</button>
        <button class="pill primary" :disabled="locked" @tap="refreshPayment">刷新付款结果</button>
      </template>
      <template v-else-if="canCancel(order)">
        <button class="pill" :disabled="locked" @tap="cancel">取消订单</button>
        <button v-if="payable" class="pill primary" :disabled="locked" @tap="preparePayment">去付款 {{ money(order.snapshot?.totalFen) }}</button>
      </template>
      <button v-else-if="action === 'confirm'" class="pill primary" :disabled="locked" @tap="confirmDelivery">确认收货</button>
      <button v-else-if="action === 'review'" class="pill primary" :disabled="locked" @tap="editing=true">评价订单</button>
    </view>
    <view v-if="payment || (editing && action === 'review')" class="veil">
      <view v-if="payment" class="sheet">
        <text class="section">本机模拟支付 · {{ money(payment.amountFen) }}</text>
        <text>仅供本机体验，不会真实收款。</text>
        <view class="row">
          <button class="pill" @tap="payment=null">返回</button>
          <button class="pill primary" :disabled="locked || !payable" @tap="confirmPayment">确认模拟付款</button>
        </view>
      </view>
      <view v-else class="sheet">
        <text class="section">评价订单</text>
        <text class="hint">每笔订单只能评价一次，评价不会公开展示。</text>
        <view class="stars">
          <button v-for="n in [1,2,3,4,5]" :key="n" :aria-label="n + ' 星'" :class="{ selected: score >= n }" :disabled="locked" @tap="score=n">{{ score >= n ? '★' : '☆' }}</button>
        </view>
        <textarea v-model="comment" :disabled="locked" :maxlength="1000" placeholder="说说这次购物感受（选填）" />
        <text :class="commentLength > 500 ? 'warning' : 'hint'">{{ commentLength }} / 500{{ commentLength > 500 ? '，请精简到 500 字以内' : '' }}</text>
        <view class="row">
          <button class="pill" :disabled="locked" @tap="editing=false">取消</button>
          <button class="pill primary" :disabled="locked || !validReview(score,comment)" @tap="submitReview">提交评价</button>
        </view>
      </view>
    </view>
  </view>
</template>
<script setup>
import { ref, computed, watch, onUnmounted } from 'vue'
import { switchOrders } from '@/components/cocoflash/order-center.mjs'
import OrderIcon from '@/components/cocoflash/OrderIcon.vue'
import OrderItem from '@/components/cocoflash/OrderItem.vue'
import AfterSale from '@/components/cocoflash/AfterSale.vue'
import { specification } from './after-sale-logic.mjs'
import { onLoad, onShow, onPullDownRefresh } from '@dcloudio/uni-app'
import { call, token } from './buyer-api'
import { cartScope, readIntent, clearIntent, retainCancelledIntent, markSubmitted, wasSubmitted, wasRetained, restoreCancelledOrder, wasRestored, readRestoreIntent, writeRestoreIntent, clearRestoreIntent, markShortages } from './cart-store'
import { sameShipment, sameCenterOrder, paymentReceipt, deliveryAction, validReview, detailStateText, formatServerTime, remainingSeconds, countdown, canStartPayment, canCancel, isOriginalOrder, isOriginalOrderNo, matchesRestoreLines, validShipment, provenShipment, signatureText, orderReason, orderMessageTone, paymentDisplayConflict, shipmentIncompleteText, customerReason, earlierShipment, showShipment, showPaidDetails } from './order-logic.mjs'
import { money, isLocalApi } from '@/components/cocoflash/catalog-logic.mjs'
import { catalogApiBase } from '@/components/cocoflash/mode'
const order=ref(null), error=ref(''), loading=ref(false), busy=ref(false), payment=ref(null), now=ref(Date.now()), restored=ref(false), restorePending=ref(false), cartRetained=ref(false), shipment=ref(null), shipmentError=ref(''), shipmentLoading=ref(false)
let orderNo='', generation=0, shipmentAttempt=0, activeScope='', timer=setInterval(()=>{now.value=Date.now()},1000)
const remaining=computed(()=>remainingSeconds(order.value?.paymentDeadline,now.value))
function values(v,d){return specification(v,d)}
function parcelLineName(id){const line=order.value?.lines?.find(x=>x.lineId===id);return line ? line.displayName+' · '+values(line.values,line.dimensions) : '原订单货品'}
function shipmentState(state){return ({UNKNOWN:'物流待核实',NOT_SHIPPED:'尚未发货',PARTIAL:'部分发货',SHIPPED:'已发齐'})[state] || '物流待核实'}

const entry=ref(null), centerError=ref(''), score=ref(0), comment=ref(''), editing=ref(false)
const pending=ref(false), resultOpen=ref(false)
const afterSaleOpen = ref(false), afterSaleDraft = ref(null)
function resetAfterSale() {
  afterSaleOpen.value = false
  afterSaleDraft.value = null
}
const commentLength=computed(()=>Array.from(comment.value).length)
const local=isLocalApi(catalogApiBase)
const locked=computed(()=>busy.value || loading.value || shipmentLoading.value)
const receipt=computed(()=>paymentReceipt(order.value,entry.value))
const displayConflict=computed(()=>!!receipt.value && paymentDisplayConflict(order.value,entry.value))
const success=computed(()=>resultOpen.value && !!receipt.value && !displayConflict.value && ['SHIP','RECEIVE'].includes(entry.value.category) && ['PAID','PAID_PENDING_HANDOFF','PAID_WAIT_WAREHOUSE','SHIPPED'].includes(order.value.state))
const checking=computed(()=>['PAYMENT_CHECK_PENDING','PAYMENT_UNCERTAIN','PAYMENT_REVIEW','CANCEL_PENDING_PAYMENT_CHECK'].includes(order.value?.state) || (order.value?.state==='WAIT_PAY' && (pending.value || entry.value?.category==='CHECK')))
const payable=computed(()=>!checking.value && local && entry.value?.category==='PAY' && !entry.value.payment && canStartPayment(order.value,now.value))
const closed=computed(()=>['CANCELLED','REFUNDED','SHORTAGE'].includes(order.value?.state))
const address=computed(()=>order.value?.snapshot?.address)
const boxes=computed(()=>order.value?.lines?.reduce((sum,line)=>sum+line.boxes,0))
const shipmentChanged=computed(()=>!loading.value && !shipmentLoading.value && !shipmentError.value &&
  (entry.value?.canConfirm || entry.value?.canReview) && !sameShipment(shipment.value,entry.value.confirmationShipment))
const action=computed(()=>loading.value || shipmentLoading.value || shipmentError.value ? '' : deliveryAction(order.value,entry.value,shipment.value))
const paymentStatus=computed(()=>{
  if(checking.value)return '正在确认付款'
  if(receipt.value && !displayConflict.value)return '已付款（模拟）'
  if(showPaidDetails(order.value))return '付款凭证待核实'
  if(['WAIT_PAY','CANCELLED','SHORTAGE'].includes(order.value?.state))return '未付款'
  return '待核实'
})
const icon=computed(()=>success.value?'ok':checking.value?'clock':closed.value?'close':action.value==='review'?'review':shipment.value?.packages?.length?'truck':order.value?.state==='WAIT_PAY'?'wallet':'parcel')
const headline=computed(()=>{
  if(success.value)return '模拟付款成功'
  if(checking.value)return '付款确认中'
  if(showPaidDetails(order.value) && (!receipt.value || displayConflict.value))return '付款凭证待核实'
  if(action.value==='confirm')return '待收货'
  if(action.value==='review')return '待评价'
  if(entry.value?.category==='DONE' && entry.value.review)return '已完成'
  if(entry.value?.category==='CHECK')return customerReason(entry.value.statusText) || '订单待核实'
  if(entry.value?.category==='SHIP' && customerReason(entry.value.statusText))return entry.value.statusText
  return detailStateText(order.value,shipment.value,loading.value || shipmentLoading.value || shipmentError.value)
})

const tone = text => orderMessageTone(order.value, entry.value, text)
const headlineTone = computed(() => tone(headline.value))
const paymentTone = computed(() => tone(paymentStatus.value))
const confirmationTone = computed(() => tone('已确认收货'))
const reason = computed(() => {
  const text = orderReason(order.value)
  if (checking.value && ['正在确认付款','正在确认付款，请勿重复支付。','付款确认中'].includes(text)) return ''
  if (tone(text) === 'unverified') return ''
  return text === headline.value && headlineTone.value === 'positive' ? '' : text
})
const reasonTone = computed(() => tone(reason.value))

let activeToken
function sameSession(){return activeScope===cartScope() && activeToken===token() && !!activeToken}
function currentOrderScope(){if(!sameSession()){load();return false}return true}
function copy(value){if(currentOrderScope())uni.setClipboardData({data:value})}
function shortageName(id){return order.value?.lines?.find(x=>String(x.skuId)===String(id))?.displayName || '原订单货品'}
function pendingKey(){return 'cocoflash-payment-pending:'+activeScope+':'+orderNo}
function setPending(value){
  pending.value=value
  try{
    if(value)uni.setStorageSync(pendingKey(),true)
    else uni.removeStorageSync?.(pendingKey())
    return true
  }catch{
    error.value='本机付款记录无法保存，请核对原订单。'
    return false
  }
}

async function loadCenter(attempt,request){
  const current=()=>attempt===generation && request===shipmentAttempt
  try{
    const data=await call('/order/cocoflash/center/detail?orderNo='+encodeURIComponent(orderNo))
    if(!current() || !currentOrderScope())return
    if(!sameCenterOrder(order.value,data))throw new Error()
    entry.value=data
    if(receipt.value && resultOpen.value && pending.value)setPending(false)
  }catch{
    if(!current() || !currentOrderScope())return
    entry.value=null
    centerError.value='订单进度待核实。'
  }
}

async function loadShipment(){
  if(!currentOrderScope() || !showShipment(order.value) || busy.value)return
  const attempt=generation, request=++shipmentAttempt
  shipmentLoading.value=true
  shipmentError.value=''
  centerError.value=''
  try{
    const data=await call('/order/cocoflash/shipment?orderNo='+encodeURIComponent(orderNo))
    if(attempt!==generation || request!==shipmentAttempt || !currentOrderScope())return
    if(!validShipment(data,order.value) || (data.packages.length && !provenShipment(order.value,data)))throw new Error()
    shipment.value=data
  }catch{
    if(attempt!==generation || request!==shipmentAttempt || !currentOrderScope())return
    shipmentError.value=shipment.value && provenShipment(order.value,shipment.value) ? '物流读取失败，请重试；已显示上次确认的资料。' : '物流资料待核实，请重试。'
  }
  // The shipment read may update the cache used by the center's eligibility decision.
  await loadCenter(attempt, request)
  if(attempt===generation && request===shipmentAttempt)shipmentLoading.value=false
}

async function load(){
  if(busy.value && sameSession())return
  const attempt=++generation
  shipmentAttempt++
  shipmentLoading.value=false
  loading.value=false
  busy.value=false
  payment.value=null
  editing.value=false
  entry.value=null
  error.value=''
  centerError.value=''
  if(!sameSession()){
    resetAfterSale()
    activeScope=cartScope()
    activeToken=token()
    order.value=null
    shipment.value=null
    shipmentError.value=''
    restored.value=false
    restorePending.value=false
    cartRetained.value=false
    pending.value=false
    resultOpen.value=false
    score.value=0
    comment.value=''
  }
  if(!activeToken){error.value='请先登录后查看订单';return}
  if(!isOriginalOrderNo(orderNo)){error.value='订单号无效';return}
  loading.value=true
  try{
    const data=await call('/order/cocoflash/detail?orderNo='+encodeURIComponent(orderNo))
    if(attempt!==generation)return
    if(!sameSession())return await load()
    if(!isOriginalOrder(data)||data.orderNo!==orderNo)throw new Error('订单返回不完整')
    if(local && typeof uni!=='undefined' && uni.getStorageSync?.(pendingKey())===true)pending.value=true
    if(pending.value || ['PAYMENT_CHECK_PENDING','PAYMENT_UNCERTAIN'].includes(data.state))resultOpen.value=true
    if(pending.value && ['CANCELLED','REFUNDED','SHORTAGE'].includes(data.state))setPending(false)
    order.value=data
    retainCancelledIntent(data)
    if(data.state==='SHORTAGE')markShortages(data.shortages)
    restored.value=wasRestored(orderNo)
    restorePending.value=!!readRestoreIntent(orderNo)
    if(markSubmitted(data)||wasSubmitted(orderNo)){
      cartRetained.value=wasRetained(orderNo)
      if(readIntent()?.orderNo===orderNo)clearIntent()
    }
    if(!showShipment(data)){
      shipment.value=null
      shipmentError.value=''
      await loadCenter(attempt,shipmentAttempt)
    }else await loadShipment()
  }catch(e){
    if(attempt!==generation)return
    if(!sameSession())return await load()
    order.value=null
    error.value=e.message||'订单读取失败'
  }finally{if(attempt===generation)loading.value=false}
}

function confirmDelivery(){
  if(!currentOrderScope() || locked.value || action.value!=='confirm')return
  const version=entry.value.shipmentVersion, attempt=generation, request=shipmentAttempt
  uni.showModal({title:'确认整单收货？',content:'请确认已收到这笔订单的全部 '+shipment.value.packages.length+' 个包裹，共 '+shipment.value.shippedBoxes+' 盒。确认后可以评价订单。',confirmText:'全部收到',cancelText:'还没收齐',
    success:r=>{
      if(!r.confirm || attempt!==generation || request!==shipmentAttempt || version!==entry.value?.shipmentVersion)return
      return submitAction('confirm',{orderNo,shipmentVersion:version})
    }})
}
function submitReview(){
  if(!editing.value || !validReview(score.value,comment.value))return
  return submitAction('review',{orderNo,score:score.value,comment:comment.value.trim()})
}
async function submitAction(kind,body){
  if(!currentOrderScope() || locked.value || action.value!==kind)return
  const attempt=generation
  busy.value=true
  error.value=''
  try{
    const data=await call('/order/cocoflash/center/'+kind,'POST',body)
    if(attempt!==generation || !currentOrderScope())return
    if(!sameCenterOrder(order.value,data) || !data.confirmedAt || data.canConfirm || data.shipmentVersion!==entry.value.shipmentVersion ||
       (kind==='review' && (data.review?.score!==body.score || data.review.comment!==body.comment || data.canReview)))throw new Error()
    entry.value=data
    score.value=0
    comment.value=''
  }catch{
    if(attempt!==generation || !currentOrderScope())return
    entry.value=null
    centerError.value='提交结果待核实，请刷新原单。'
  }finally{
    if(attempt===generation){editing.value=false;busy.value=false}
  }
}

function cancel(){
  if(!currentOrderScope() || locked.value || checking.value || !canCancel(order.value))return
  const attempt=generation
  uni.showModal({title:'取消订单',content:'将核对原订单并处理库存，确认取消吗？',success:async r=>{
    if(attempt!==generation || !currentOrderScope() || !r.confirm || locked.value || checking.value || !canCancel(order.value))return
    busy.value=true
    try{
      const data=await call('/order/cocoflash/cancel','POST',{orderNo})
      if(attempt!==generation || !currentOrderScope())return
      if(!isOriginalOrder(data)||data.orderNo!==orderNo)throw new Error('取消结果待核实')
      order.value=data
      retainCancelledIntent(data)
      entry.value=null
      payment.value=null
      if(!showShipment(data)){
        shipmentAttempt++
        shipment.value=null
        shipmentError.value=''
        await loadCenter(attempt,shipmentAttempt)
      }else{
        busy.value=false
        await loadShipment()
      }
    }catch(e){
      if(attempt===generation && currentOrderScope())error.value=e.message||'取消结果待核实，请刷新原单'
    }finally{if(attempt===generation)busy.value=false}
  }})
}
async function restore(){
  if(!currentOrderScope())return
  if(!order.value||!['CANCELLED','REFUNDED'].includes(order.value.state)||locked.value||restored.value)return
  const attempt=generation;let intent=readRestoreIntent(orderNo)
  if(!intent){intent={restoreKey:'restore-'+Date.now().toString(36)+'-'+Math.random().toString(36).slice(2)+Math.random().toString(36).slice(2)};try{writeRestoreIntent(orderNo,intent)}catch(e){error.value=e.message;return}}
  restorePending.value=true;busy.value=true;error.value=''
  try{
    const data=await call('/order/cocoflash/restore-cart','POST',{orderNo,restoreKey:intent.restoreKey})
    if(attempt!==generation||!sameSession())return
    if(data?.orderNo!==orderNo)throw new Error('放回结果待核实')
    if(data.code==='ALREADY_RESTORED' && Array.isArray(data.lines) && data.lines.length===0){clearRestoreIntent(orderNo);restorePending.value=false;restored.value=true;error.value='此订单已在其他设备处理过';return}
    if(data.code!=='RESTORED'||!matchesRestoreLines(order.value,data.lines))throw new Error('放回结果待核实')
    const changed=restoreCancelledOrder(order.value);clearRestoreIntent(orderNo);restorePending.value=false;restored.value=true;uni.showToast({title:changed?'已处理购物车':'已经处理过',icon:'none'})
  }catch(e){if(attempt===generation&&sameSession())error.value=(e.message||'放回结果待核实')+'，请继续确认。'}finally{if(attempt===generation){busy.value=false;if(!sameSession())await load()}}
}
function continueShopping(){if(!currentOrderScope())return;if(readIntent()?.orderNo===orderNo)clearIntent();uni.switchTab({url:'/pages/menu/menu'})}
async function preparePayment(){
  if(!currentOrderScope() || locked.value || payment.value || !payable.value)return
  const attempt=generation
  busy.value=true
  error.value=''
  try{
    const data=await call('/order/cocoflash/payment/prepare','POST',{orderNo})
    if(attempt!==generation || !currentOrderScope())return
    if(data?.mode!=='LOCAL_SIMULATOR'||data.orderNo!==orderNo||typeof data.requestId!=='string'||!data.requestId.trim()||
       !Number.isSafeInteger(data.paymentDeadline)||!Number.isSafeInteger(data.serverNow)||data.paymentDeadline<=data.serverNow||
       !Number.isSafeInteger(data.amountFen)||data.amountFen<=0||data.amountFen!==order.value.snapshot?.totalFen)throw new Error('当前付款方式暂不可用')
    payment.value=data
  }catch(e){
    if(attempt===generation && currentOrderScope())error.value=e.message||'付款方式暂不可用'
  }finally{if(attempt===generation)busy.value=false}
}
function confirmPayment(){
  if(!currentOrderScope() || !payment.value || !payable.value || locked.value)return
  const attempt=generation, requestId=payment.value.requestId
  uni.showModal({title:'本机模拟付款',content:'这是本机模拟，不会真实收款。确认继续吗？',success:async r=>{
    if(attempt!==generation || !currentOrderScope() || !r.confirm || locked.value ||
       requestId!==payment.value?.requestId || !payable.value || !canStartPayment(order.value,Date.now()))return
    payment.value=null
    resultOpen.value=true
    if(!setPending(true))return
    busy.value=true
    try{
      await call('/order/cocoflash/payment/mock-confirm','POST',{orderNo,requestId})
    }catch{
      // A lost response can follow a committed payment. Re-read only the original.
    }
    if(attempt!==generation || !currentOrderScope())return
    busy.value=false
    await load()
  }})
}
async function refreshPayment(){
  if(!currentOrderScope() || locked.value || !checking.value)return
  const attempt=generation
  busy.value=true
  if(local && ['WAIT_PAY','PAYMENT_CHECK_PENDING','PAYMENT_UNCERTAIN'].includes(order.value.state)){
    try{
      const data=await call('/order/cocoflash/payment/refresh','POST',{orderNo})
      if(attempt!==generation || !currentOrderScope())return
      if(isOriginalOrder(data) && data.orderNo===orderNo && data.state==='WAIT_PAY' && data.canPay===true &&
         data.paidAt==null && data.snapshot?.totalFen===order.value.snapshot?.totalFen)setPending(false)
    }catch{
      // Still query the original order. A failed refresh never authorizes another charge.
    }
  }
  if(attempt!==generation || !currentOrderScope())return
  busy.value=false
  await load()
}
function allOrders(){if(currentOrderScope())switchOrders({switchTab:options=>uni.switchTab(options)},activeScope,'ALL')}
function back(){uni.switchTab({url:'/pages/order/order'})}
onLoad(options => {
  const next = String(options?.orderNo || '')
  if (next !== orderNo) resetAfterSale()
  orderNo = next
})
onShow(load)
watch(() => !success.value && showPaidDetails(order.value), mounted => {
  if (!mounted) afterSaleOpen.value = false
})
onPullDownRefresh(async () => {
  try {
    if (sameSession() && (locked.value || payment.value || editing.value || afterSaleOpen.value)) return
    await load()
  } finally {
    uni.stopPullDownRefresh()
  }
})
onUnmounted(()=>{generation++;clearInterval(timer);resetAfterSale()})
</script>
<style scoped>
.page{min-height:100vh;background:#f5f6fa;font-size:14px;line-height:1.5;color:#20253e;overflow-wrap:anywhere}
.titlebar,.row,.heading,.fact,.footer,.stars,.hero,.hero-icon{display:flex;align-items:center}
.titlebar{position:sticky;top:0;z-index:5;justify-content:center;height:52px;padding-top:var(--status-bar-height);box-sizing:content-box;background:#fff;font-size:17px;font-weight:650}
.page button{font:inherit;color:inherit;padding:0;margin:0;border:none;background:none;line-height:1.5}
.page button::after{border:0}
.page button[disabled]{opacity:.55}
.page .back{position:absolute;left:14px;bottom:0;height:52px;font-size:14px;color:#535b72}
.body{max-width:530px;margin:auto;padding:12px 12px calc(92px + env(safe-area-inset-bottom));background:linear-gradient(#ede9ff,transparent 255px);box-sizing:border-box}
.hero{padding:10px 5px 20px;gap:13px}
.hero-icon{border-radius:50%;justify-content:center;flex:none;background:white;width:46px;height:46px}
.success .hero-icon{background:#147764}
.intro,.card,.parcel,.sheet,.note{display:flex;flex-direction:column}
.intro{font-size:13px;color:#625e7b}
.headline{font-size:22px;font-weight:700;color:#20253e;margin-bottom:4px}
.success .headline,.success .intro,.positive{color:#147764}
.neutral,.unverified{color:#687085}
.order-reason{padding:11px;font-size:12px;border-radius:10px;margin-bottom:10px}
.order-reason.positive{background:#e8f7f1}
.order-reason.neutral{background:#f5f6fa}
.card{background:white;border-radius:18px;padding:16px;margin-bottom:11px;box-shadow:0 2px 6px rgba(36,43,83,.06);gap:12px}
.row,.fact{justify-content:space-between;gap:10px}
.heading{gap:6px}
.section{font-size:15px;font-weight:650}
.fact{font-size:13px;align-items:baseline;text-align:right;font-variant-numeric:tabular-nums}
.fact>text:first-child{color:#687085;flex:none}
.fact>view{min-width:0;word-break:break-all}
.rule,.parcel{border-top:1px solid #eeeff5;padding-top:14px}
.price{font-size:19px;font-weight:700;line-height:1.1}
.address,.hint{font-size:12px;color:#687085}
.address{padding-left:26px;margin-top:-6px}
.parcel{gap:10px}
.note,.warning{padding:11px;font-size:12px;border-radius:10px}
.note{background:#f5f6fa;color:#62677e;gap:5px}
.warning{background:#fff1eb;color:#a23b1d;display:block;margin-bottom:10px}
.page .link,.tag{font-size:12px;color:#6745d9;font-weight:600;margin-left:6px;flex:none;white-space:nowrap}
.footer,.sheet{background:white;padding:12px 16px calc(12px + env(safe-area-inset-bottom));box-sizing:border-box;width:100%;max-width:530px}
.footer{position:fixed;z-index:4;bottom:0;left:0;right:0;margin:auto;gap:9px;border-top:1px solid #eeeff5}
.page .pill{border:1px solid #dfe1ec;border-radius:40px;padding:0 9px;min-height:42px;font-size:14px;font-weight:550;flex:1;display:flex;justify-content:center;align-items:center}
.page .primary{background:#6745d9;color:white;border-color:#6745d9;flex:1.4}
.veil{position:fixed;z-index:8;inset:0;display:flex;align-items:flex-end;justify-content:center;background:rgba(17,19,42,.4)}
.sheet{padding:20px 19px calc(24px + env(safe-area-inset-bottom));border-radius:23px 23px 0 0;gap:14px}
.sheet textarea{box-sizing:border-box;width:100%;height:100px;background:#f5f6fa;padding:12px;border-radius:12px;font-size:14px}
.stars{justify-content:center}
.stars button{width:46px;font-size:31px;color:#9095aa}
.stars .selected{color:#6745d9}
@media(max-width:370px){.body{padding-left:9px;padding-right:9px}.card{padding:13px}.intro{font-size:12px}.page .back{font-size:13px;left:9px}}
</style>
