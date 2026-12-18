<template>
  <view>
    <view v-if="!expanded" class="entry-row">
      <button v-if="pending || cases.length || error || (!listLoaded && hasBaseline) || ledgerUncertain" class="entry" size="mini" @tap="openPanel(false)">售后进度</button>
      <button v-else-if="canApply" class="entry" size="mini" @tap="openPanel(true)">申请售后</button>
    </view>
    <view v-if="expanded" class="overlay"><view class="card">
    <view class="heading"><text class="section">{{ editing && !pending ? '申请售后' : '售后进度' }}</text><button size="mini" :disabled="busy" @tap="closePanel">收起</button></view>
    <text v-if="error" class="warning">{{ error }}</text>
    <text v-if="pending" class="warning">上次提交结果待确认。请继续确认原申请，避免重复提交。</text>
    <button v-if="pending" :disabled="busy" @tap="submit">继续确认原申请</button>
    <button v-else-if="!editing && canApply" @tap="editing=true">申请售后</button>
    <view v-if="editing && !pending" class="line">
      <text>请选择原商品、包裹和盒数</text>
      <text v-if="procurementReturnDays != null" class="hint">采购退货期限：签收后 {{ procurementReturnDays }} 天。</text>
      <view v-for="line in order.lines" :key="line.lineId" class="line">
        <text>{{ line.displayName }} · {{ specification(line.values,line.dimensions) }}（原订单 {{ line.boxes }} 盒，可申请 {{ remaining(line) }}）</text>
        <view v-for="option in options(line)" :key="option.id" class="line">
          <text>{{ option.label }}</text><text v-if="option.signatureRequired" class="hint">签收信息待核实，提交后工作人员会协助确认。</text><input type="number" placeholder="申请盒数，不申请留空" :value="counts[option.id] || ''" @input="setCount(option.id,$event.detail.value)" />
        </view>
      </view>
      <text>售后类型</text><picker :range="remedyLabels" @change="remedyIndex=Number($event.detail.value)"><view class="field">{{ remedyLabels[remedyIndex] }} ▾</view></picker>
      <text>申请原因</text><picker :range="reasonLabels" @change="reasonIndex=Number($event.detail.value)"><view class="field">{{ reasonLabels[reasonIndex] }} ▾</view></picker>
      <view v-if="reason.code==='PERSONAL'"><text>包装是否保持密封？</text><picker :range="sealLabels" @change="sealIndex=Number($event.detail.value)"><view class="field">{{ sealLabels[sealIndex] }} ▾</view></picker></view>
      <textarea v-model="details" maxlength="500" placeholder="补充说明（选填）" />
      <text class="hint">提交后由工作人员审核可申请的数量和处理方式。</text>
      <button class="primary" :disabled="busy || !canApply" @tap="submit">提交申请</button><button :disabled="busy" @tap="closePanel">返回订单</button>
    </view>
    <view v-if="!listLoaded && hasBaseline">
      <view v-for="line in order.lines || []" :key="line.lineId" class="hint">{{ line.displayName }} · {{ specification(line.values,line.dimensions) }}：上次核实可申请 {{ available(line) }} 盒，最新数量待核实</view>
    </view>
    <text v-else-if="ledgerUncertain" class="warning">申请记录不完整，最新可申请数量待核实，请刷新。</text>
    <template v-if="!editing || cases.length || pending || error || ledgerUncertain || !listLoaded"><text class="section">申请记录</text><text v-if="!cases.length" class="hint">{{ listLoaded ? '暂无售后记录' : '记录待读取' }}</text>
    <view v-for="entry in caseEntries" :key="entry.item.afterSaleNo" class="line">
      <text>{{ listLoaded ? entry.item.decision.statusText : '售后状态待核实' }}</text><text>售后号 {{ entry.item.afterSaleNo }}</text>
      <button size="mini" @tap="openCase(entry.item.afterSaleNo, entry)">查看详情</button>
    </view><button size="mini" :disabled="busy" @tap="loadCases">刷新申请记录</button></template>
    <view v-if="current" class="line">
      <text class="section">售后详情</text><text v-if="!detailFresh" class="warning">以下是上次读取的记录，最新进度待核实。</text><text>售后号 {{ current.afterSaleNo }} · 原单 {{ current.orderNo }}</text><text>售后审核：{{ detailFresh ? current.decision.statusText : '售后状态待核实' }}</text>
      <template v-if="detailFresh"><text v-if="current.simulated" class="hint">本地模拟：不会产生真实微信退款。</text><text v-if="detailFresh && current.decision.amountFen != null">审核金额：¥{{ (current.decision.amountFen/100).toFixed(2) }}</text><text v-if="current.returnAddress">退货地址及说明：{{ current.returnAddress }}</text><text v-if="current.decisionReason">审核说明：{{ current.decisionReason }}</text><text v-if="current.decision.reason" class="warning">待核实：{{ current.decision.reason }}</text><text v-if="current.automaticRefund">自动处理：{{ automaticText(current.automaticRefund) }}</text><text v-if="mixedShipmentNotice(current,order,shipment)" class="warning">{{ mixedShipmentNotice(current,order,shipment) }}</text><text v-for="(action,index) in current.fulfilmentActions || []" :key="index">{{ lineName(action.lineId) }} · {{ action.boxes }} 盒 · {{ autoActionText(action.outcome) }}</text>
      <text>申请方式：{{ remedyText(current.remedy) }} · 原因：{{ reasonText(current.reasonCode) }}</text>
      <text v-for="(line,index) in current.lines || []" :key="index">{{ lineName(line.lineId) }} · {{ line.boxes }} 盒{{ line.effectiveBoxes != null && line.effectiveBoxes !== line.boxes ? (current.receiptVerified === true && line.occupiedBoxes === line.effectiveBoxes ? ' · 已核实 ' : ' · 待核实 ') + line.effectiveBoxes + ' 盒' : '' }}{{ line.parcelId ? ' · 包裹 '+line.parcelId : '' }}</text>
      <template v-if="(current.approvedRemedy || current.remedy) === 'RETURN_REFUND'">
      <text>退货运费：{{ postageText(current.returnPostage) }}</text><text>寄回运单：{{ current.trackingNo || '暂无' }}</text>
      <text v-if="current.decision.status==='AWAIT_RETURN'" class="hint">{{ current.returnAddress ? '请按上方地址和说明寄回。' : '寄回地址与具体安排待工作人员提供，请确认后再寄回。' }}</text>
      <view v-for="active in [caseContext(current)]" :key="active.item.afterSaleNo" v-if="current.decision.actions.includes('TRACK') && detailFresh"><input :value="tracking" @input="setTracking(active,$event.detail.value)" placeholder="填写寄回运单号" /><button size="mini" :disabled="busy" @tap="saveTracking(active)">提交寄回运单</button></view>
      <text v-if="current.receiptReason">收货说明：{{ current.receiptReason }}</text><text>仓库退件收货：{{ (current.warehouseReceipts?.length || current.warehouseReceiptItems?.length) ? (current.receiptVerified === true ? '已核实收货记录' : '已有收货记录，仍以核实结果为准') : '尚未确认收货' }}</text><text v-for="(receipt,index) in current.warehouseReceipts || []" :key="index">{{ lineName(receipt.lineId) }} · {{ receipt.boxes }} 盒 · 批号 {{ receipt.lot || '待核实' }} · {{ receipt.result || '待核实' }}</text>
      <text v-for="(receipt,index) in current.warehouseReceiptItems || []" :key="'item-'+index">{{ current.receiptVerified === true ? '已核实收货记录' : '待核实收货记录' }}：{{ lineName(receipt.lineId) }} · {{ receipt.boxes }} 盒 · 批号 {{ receipt.lot || '待核实' }} · {{ receipt.result || '待核实' }}</text></template><text v-if="current.refundReason">退款说明：{{ current.refundReason }}</text>
      </template><text>{{ current.simulated ? '模拟退款' : '微信退款' }}：{{ detailFresh ? current.decision.refundText : '退款结果待核实' }}</text><text v-if="current.decision.refundNo" class="hint">退款编号 {{ current.decision.refundNo }}</text><view v-for="active in [caseContext(current)]" :key="active.item.afterSaleNo"><button v-if="current.decision.actions.includes('CHECK')" size="mini" :disabled="busy" @tap="refreshCase(active)">核对售后进度</button></view>
    </view>
  </view>
  </view>
  </view>
</template>
<script setup>
import { ref, computed, watch } from 'vue'
import { call } from '@/pages-cocoflash/buyer-api'
import { cartScope } from '@/pages-cocoflash/cart-store'
import { formatServerTime, parseServerTime } from '@/pages-cocoflash/order-logic.mjs'
import { reasons, specification, validCase, matchesRequest, sameCaseIdentity, validPending, makeRequest, autoActionText, mixedShipmentNotice } from '@/pages-cocoflash/after-sale-logic.mjs'
const props=defineProps({order:{type:Object,required:true},shipment:{type:Object,default:null},draft:{type:Object,default:null}})
const emit=defineEmits(['session-change','panel-change','save-draft'])
const limits=ref([]), serverCanApply=ref(false), procurementReturnDays=ref(null)
const expanded=ref(false)
function openPanel(apply) { expanded.value=true; if (apply) editing.value=true; emit('panel-change',true) }
function saveDraft() { if (boundScope && boundScope===cartScope() && boundOrder===props.order.orderNo) emit('save-draft',{scope:boundScope,order:boundOrder,counts:{...counts.value},details:details.value,remedyIndex:remedyIndex.value,reasonIndex:reasonIndex.value,sealIndex:sealIndex.value,tracking:Object.fromEntries(trackingDrafts)}) }
function closePanel() { if (busy.value) return; saveDraft(); expanded.value=false; emit('panel-change',false) }
const cases=ref([]), current=ref(null), pending=ref(null), error=ref(''), busy=ref(false), editing=ref(false), listLoaded=ref(false), counts=ref({}), details=ref(''), tracking=ref(''), remedyIndex=ref(0), reasonIndex=ref(0), sealIndex=ref(0)
const remedyLabels=['仅退款','退货退款'], sealLabels=['请选择','保持密封','已拆封']
const availableReasons=computed(()=>['STORE','WHOLESALE'].includes(props.order.snapshot?.role) ? reasons.filter(x=>x.code==='QUALITY') : reasons)
const reasonLabels=computed(()=>availableReasons.value.map(x=>x.label)), reason=computed(()=>availableReasons.value[reasonIndex.value] || availableReasons.value[0])
const detailFresh=ref(false), hasBaseline=ref(false), ledgerUncertain=ref(false), trackingDirty=ref(false)
const caseEntries=computed(()=>cases.value.map(item=>listContext(item)))
const canApply=computed(()=>listLoaded.value && serverCanApply.value)
let epoch=0, boundScope='', boundOrder='', selection=0, listRun=0, trackingRevision=0, confirmed=new Map(), trackingDrafts=new Map()
function caseContext(item) { return {item,generation:selection,scope:boundScope,order:boundOrder,epoch} }
function listContext(item) { return {item,scope:boundScope,order:boundOrder,epoch} }
function activeList(context,id) {
  return !!context && context.item?.afterSaleNo===id && cases.value.includes(context.item) && context.scope===boundScope && context.scope===cartScope() && context.order===boundOrder && context.order===props.order.orderNo && context.epoch===epoch
}
function activeCase(context) {
  return !!context && !!current.value && context.generation===selection && context.epoch===epoch && context.scope===boundScope && context.scope===cartScope() && context.order===boundOrder && context.order===props.order.orderNo && Array.isArray(context.item?.lines) && sameCaseIdentity(context.item,current.value)
}
function setTracking(context,value) {
  if (!activeCase(context) || !detailFresh.value || !current.value.decision.actions.includes('TRACK') || typeof value!=='string') return
  tracking.value=value
  trackingDirty.value=true
  trackingDrafts.set(current.value.afterSaleNo,value)
  trackingRevision++
}
function storageKey(){const scope=cartScope();return scope && props.order?.orderNo ? scope+':after-sale:'+props.order.orderNo : ''}
function lineName(id){const line=props.order.lines?.find(x=>x.lineId===id);return line ? line.displayName+' · '+specification(line.values,line.dimensions) : '原订单商品'}
function automaticText(value){const rule=({WITHIN_60:'快速申请',MONTHLY_WHOLE:'整单申请'})[value?.ruleName] || '自动申请';const state=({IN_FLIGHT:'处理中，停发和退款分别核对',SUCCESS:'处理完成，退款结果见下方',FAILED:'退款未成功，待处理'})[value?.state] || '处理状态待核实';return rule+' · '+state}
function remedyText(value){return ({REFUND_ONLY:'仅退款',RETURN_REFUND:'退货退款'})[value] || '待核实'}
function reasonText(value){return reasons.find(x=>x.code===value)?.label || '待核实'}
function postageText(value){return ({NONE:'不涉及退货',BUYER:'买家承担',SELLER:'商家承担',PENDING_REVIEW:'待审核'})[value] || '待核实'}
function options(line){return limits.value.filter(x=>x.lineId===line.lineId && x.selectable===true).map(x=>({id:line.lineId+':'+x.parcelId,lineId:line.lineId,parcelId:x.parcelId || null,signatureRequired:x.signatureRequired===true,label:x.parcelId ? `包裹 ${x.trackingNo || x.parcelId} · 可申请 ${x.boxes} 盒${x.deadline ? ' · 申请期限至 '+x.deadline : ''}` : `不指定包裹 · 可申请 ${x.boxes} 盒`}))}
function available(line) { return limits.value.find(x=>x.lineId===line.lineId && x.parcelId==='')?.boxes ?? 0 }
function remaining(line) { return listLoaded.value ? available(line)+' 盒' : '待核实' }
function setCount(id,value){if(!same(boundScope,epoch))return;counts.value={...counts.value,[id]:value}}
function same(scope,run){
  if(run!==epoch)return false
  if(scope!==cartScope()||scope!==boundScope||boundOrder!==props.order.orderNo){
    epoch++;cases.value=[];current.value=null;detailFresh.value=false;pending.value=null;editing.value=false;counts.value={};details.value='';tracking.value='';trackingDirty.value=false;trackingRevision++;listLoaded.value=false;hasBaseline.value=false;ledgerUncertain.value=false;error.value='';busy.value=false
    emit('session-change');return false
  }
  return true
}
function remember(item, explicit=false) {
  const prior=confirmed.get(item.afterSaleNo)
  if (prior && (!sameCaseIdentity(item,prior) || (prior.decision.refundNo && item.decision.refundNo!==prior.decision.refundNo))) throw Error('售后记录身份不匹配')
  if ([...confirmed.values()].some(x=>x.requestKey===item.requestKey && x.afterSaleNo!==item.afterSaleNo)) throw Error('申请编号与记录不匹配')
  if (prior) {
    const oldTime=prior.decision.version, newTime=item.decision.version
    if (newTime.length < oldTime.length || (newTime.length===oldTime.length && newTime < oldTime) || (newTime===oldTime && JSON.stringify(item.decision)!==JSON.stringify(prior.decision))) return false
  }
  confirmed.set(item.afterSaleNo,item)
  return true
}
function updateLedger(item) {
  cases.value=[item,...cases.value.filter(x=>x.afterSaleNo!==item.afterSaleNo)]
}
async function loadCases() {
  const scope=cartScope(), run=epoch, no=props.order.orderNo, request=++listRun
  if (!scope || !same(scope,run)) return
  listLoaded.value=false
  detailFresh.value=false
  try {
    const data=await call('/order/cocoflash/after-sales/overview?orderNo='+encodeURIComponent(no))
    if (!same(scope,run) || request!==listRun) return
    if (!data || (data.procurementReturnDays != null && (!Number.isSafeInteger(data.procurementReturnDays) || data.procurementReturnDays < 1)) || !Array.isArray(data.cases) || typeof data.canApply!=='boolean' || !Array.isArray(data.remaining) || data.remaining.some(x=>!props.order.lines.some(l=>l.lineId===x.lineId) || typeof x.parcelId!=='string' || typeof x.selectable!=='boolean' || (x.signatureRequired != null && typeof x.signatureRequired!=='boolean') || !Number.isSafeInteger(x.boxes) || x.boxes<0) || new Set(data.remaining.map(x=>JSON.stringify([x.lineId,x.parcelId]))).size!==data.remaining.length) throw Error('售后记录待核实')
    if (data.remaining.some(x=>x.boxes>props.order.lines.find(l=>l.lineId===x.lineId).boxes) || data.remaining.some(x=>x.parcelId && (!data.remaining.some(y=>y.lineId===x.lineId && y.parcelId==='' && x.boxes<=y.boxes))) || (data.canApply && !data.remaining.some(x=>x.parcelId==='' && x.boxes>0))) throw Error('可申请数量待核实')
    limits.value=data.remaining; serverCanApply.value=data.canApply; procurementReturnDays.value=data.procurementReturnDays ?? null
    let reliable=true
    const seen=new Set()
    for (const item of data.cases) {
      if (!validCase(item,no,props.order) || seen.has(item.afterSaleNo)) { reliable=false; continue }
      seen.add(item.afterSaleNo)
      try {
        if (!remember(item)) { reliable=false; continue }
        if (current.value?.afterSaleNo===item.afterSaleNo) {
          current.value=item
          detailFresh.value=true
          if (!trackingDirty.value) tracking.value=item.trackingNo || ''
        }
      } catch (_) { reliable=false }
    }
    if ([...confirmed.keys()].some(id=>!seen.has(id))) reliable=false
    cases.value=[...confirmed.values()]
    listLoaded.value=reliable
    if (reliable) hasBaseline.value=true
    ledgerUncertain.value=!reliable
    if (!reliable) detailFresh.value=false
    error.value=reliable ? '' : '部分记录或最新进度待核实，请刷新后再申请。'
  } catch (e) {
    if (same(scope,run) && request===listRun) {
      listLoaded.value=false
      detailFresh.value=false
      ledgerUncertain.value=true
      error.value='记录更新失败，以下是上次读取的记录，最新进度待核实。'+(e.message||'请重试')
    }
  }
}
async function openCase(id,context) {
  if (!activeList(context,id)) return
  const scope=cartScope(), run=epoch, chosen=++selection
  if (!same(scope,run)) return
  const sameCase=current.value?.afterSaleNo===id
  if (!sameCase) { current.value=null; tracking.value=trackingDrafts.get(id) || ''; trackingDirty.value=trackingDrafts.has(id); trackingRevision++ }
  detailFresh.value=false
  try {
    const data=await call('/order/cocoflash/after-sales/detail?afterSaleNo='+encodeURIComponent(id))
    if (!same(scope,run) || chosen!==selection) return
    if (!validCase(data,props.order.orderNo,props.order) || data.afterSaleNo!==id || !remember(data,true)) throw Error('售后详情待核实')
    current.value=data
    updateLedger(data)
    detailFresh.value=true
    if (!trackingDirty.value) tracking.value=data.trackingNo||''
    error.value=''
  } catch (e) {
    if (same(scope,run) && chosen===selection) error.value=e.message||'售后详情读取失败，请重试'
  }
}
async function submit() {
  if (busy.value) return
  const scope=cartScope(), run=epoch, key=storageKey()
  if (!scope || !key || !same(scope,run)) return
  error.value=''
  let payload=pending.value
  if (!payload) {
    if (!canApply.value) { error.value='请先刷新记录并核对可申请盒数'; return }
    const selected=[]
    for (const line of props.order.lines || []) for (const option of options(line)) {
      const raw=counts.value[option.id]
      if (!raw) continue
      const boxes=Number(raw), limit=limits.value.find(x=>x.lineId===option.lineId && x.parcelId===(option.parcelId || ''))
      if (!Number.isSafeInteger(boxes) || boxes<1 || !limit || boxes>limit.boxes) { error.value='申请盒数超过可申请数量'; return }
      selected.push({lineId:option.lineId,parcelId:option.parcelId,boxes})
    }
    if (!selected.length) { error.value='请选择原商品和盒数'; return }
    for (const line of props.order.lines || []) {
      const picked=selected.filter(x=>x.lineId===line.lineId)
      if (picked.some(x=>!x.parcelId) && picked.length>1) { error.value='同一商品请选择不指定包裹或具体包裹，不能同时选择'; return }
      if (picked.reduce((n,x)=>n+x.boxes,0)>available(line)) { error.value='申请盒数超过可申请数量'; return }
    }
    if (reason.value.code==='PERSONAL' && sealIndex.value===0) { error.value='请选择密封情况'; return }
    payload=makeRequest(props.order.orderNo,'as-'+Date.now().toString(36)+'-'+Math.random().toString(36).slice(2)+Math.random().toString(36).slice(2),remedyIndex.value?'RETURN_REFUND':'REFUND_ONLY',reason.value.code,details.value,sealIndex.value===1,selected)
    try { uni.setStorageSync(key,payload); pending.value=payload } catch (e) { error.value='无法保存申请，请重试'; return }
  }
  if (!validPending(payload,props.order)) { error.value='原申请信息待核实，请联系客服'; return }
  const chosen=selection
  busy.value=true
  try {
    const data=await call('/order/cocoflash/after-sales/apply','POST',payload)
    if (!same(scope,run)) return
    if (!validCase(data,payload.orderNo,props.order) || !matchesRequest(data,payload)) throw Error('申请结果待确认')
    if (!remember(data,true)) throw Error('申请结果待确认')
    updateLedger(data)
    counts.value={}; details.value=''; saveDraft()
    uni.removeStorageSync(key)
    pending.value=null
    if (chosen===selection) { current.value=data; detailFresh.value=true; tracking.value=data.trackingNo||''; trackingDirty.value=false; trackingRevision++ }
    editing.value=false
    counts.value={}
    details.value=''
    await loadCases()
  } catch (e) {
    if (same(scope,run)) {
      if (e.afterSaleRefused === true) {
        uni.removeStorageSync(key)
        pending.value=null
        counts.value=Object.fromEntries(payload.lines.map(x=>[x.lineId+':'+(x.parcelId || ''),x.boxes]))
        details.value=payload.details
        remedyIndex.value=payload.requestedRemedy==='RETURN_REFUND' ? 1 : 0
        reasonIndex.value=Math.max(0,availableReasons.value.findIndex(x=>x.code===payload.reasonCode))
        sealIndex.value=payload.sealed == null ? 0 : payload.sealed ? 1 : 2
        editing.value=true
        error.value=(e.message||'申请未通过校验')+'，请修改后重新提交。'
      } else error.value=(e.message||'提交结果待确认')+'，请继续确认原申请。'
    }
  } finally { if (run===epoch) busy.value=false }
}
async function refreshCase(context) {
  if (!activeCase(context) || busy.value || !current.value.decision.actions.includes('CHECK')) return
  const scope=cartScope(), run=epoch, id=current.value.afterSaleNo, chosen=selection
  if (!same(scope,run)) return
  busy.value=true
  try {
    const data=await call('/order/cocoflash/after-sales/refresh','POST',{afterSaleNo:id})
    if (!same(scope,run) || chosen!==selection) return
    if (!validCase(data,props.order.orderNo,props.order) || data.afterSaleNo!==id || !sameCaseIdentity(data,current.value)) throw Error('售后进度待核实')
    if (!remember(data,true)) throw Error('售后进度待核实')
    current.value=data
    updateLedger(data)
    detailFresh.value=true
    if (!trackingDirty.value) tracking.value=data.trackingNo||''
    await loadCases()
  } catch (e) {
    if (same(scope,run) && chosen===selection) { detailFresh.value=false; error.value=e.message||'售后进度待核实，请重试' }
  } finally { if (run===epoch) busy.value=false }
}
async function saveTracking(context) {
  if (!activeCase(context) || busy.value || !detailFresh.value || !current.value.decision.actions.includes('TRACK')) return
  const scope=cartScope(), run=epoch, id=current.value.afterSaleNo, chosen=selection, number=tracking.value, revision=trackingRevision
  if (!same(scope,run)) return
  busy.value=true
  try {
    const data=await call('/order/cocoflash/after-sales/tracking','POST',{afterSaleNo:id,trackingNo:number})
    if (!same(scope,run) || chosen!==selection) return
    if (!validCase(data,props.order.orderNo,props.order) || data.afterSaleNo!==id || !sameCaseIdentity(data,current.value) || data.trackingNo!==number) throw Error('运单结果待核实')
    if (!remember(data,true)) throw Error('运单结果待核实')
    current.value=data
    updateLedger(data)
    detailFresh.value=true
    if (revision===trackingRevision) { tracking.value=data.trackingNo||''; trackingDirty.value=false; trackingDrafts.delete(id); saveDraft() }
    await loadCases()
    error.value=''
  } catch (e) {
    if (same(scope,run) && chosen===selection) { detailFresh.value=false; error.value=e.message||'运单提交待核实，请重试' }
  } finally { if (run===epoch) busy.value=false }
}
watch(()=>[cartScope(),props.order.orderNo],()=>{
  epoch++
  selection++
  listRun++
  confirmed=new Map()
  trackingDrafts=new Map()
  boundScope=cartScope()
  boundOrder=props.order.orderNo
  cases.value=[]
  current.value=null
  detailFresh.value=false
  editing.value=false
  counts.value={}
  details.value=''
  procurementReturnDays.value=null
  reasonIndex.value=0
  tracking.value=''
  trackingDirty.value=false
  trackingRevision++
  busy.value=false
  listLoaded.value=false
  hasBaseline.value=false
  ledgerUncertain.value=false
  error.value=''
  const draft=props.draft
  if (draft && draft.scope===boundScope && draft.order===boundOrder) {
    counts.value={...(draft.counts || {})}; details.value=typeof draft.details==='string' ? draft.details : ''
    remedyIndex.value=Number.isInteger(draft.remedyIndex) ? draft.remedyIndex : 0
    reasonIndex.value=Number.isInteger(draft.reasonIndex) ? draft.reasonIndex : 0
    sealIndex.value=Number.isInteger(draft.sealIndex) ? draft.sealIndex : 0
    trackingDrafts=new Map(Object.entries(draft.tracking || {}).filter(([k,v])=>typeof k==='string' && typeof v==='string'))
  }
  const key=storageKey()
  pending.value=key ? uni.getStorageSync(key)||null : null
  loadCases()
},{immediate:true})
</script>
<style scoped>.entry-row{display:flex;justify-content:flex-end}.entry-row .entry{margin:0;min-height:40px;line-height:38px;padding:0 18px;border:1px solid #6745d9;border-radius:40rpx;background:white;color:#6745d9;font-size:25rpx}.overlay{position:fixed;inset:0;z-index:1000;background:rgba(32,37,62,.45);display:flex;align-items:flex-end}.overlay .card{box-sizing:border-box;width:100%;max-height:85vh;overflow-y:auto;border-radius:20px 20px 0 0;padding-bottom:calc(18px + env(safe-area-inset-bottom))}.heading{display:flex;align-items:center;justify-content:space-between}.card,.line{overflow-wrap:anywhere;background:white;padding:18px;border-radius:14px;display:flex;flex-direction:column;gap:12px}.line{padding:4px 0;border:0;border-radius:0;gap:8px}.card textarea{box-sizing:border-box;width:100%;height:72px;min-height:72px}.card button{border-radius:24px}.card .primary{background:#6745d9}.overlay{overscroll-behavior:contain}.overlay .card{overscroll-behavior:contain;-webkit-overflow-scrolling:touch}.section{font-weight:700}.hint{font-size:13px;color:#868ba1}.warning{padding:10px;background:#fff1ef;color:#a63835}.primary{background:#55519f;color:white;width:100%}.field,input,textarea{background:#f7f7fc;padding:10px;border-radius:8px}</style>
