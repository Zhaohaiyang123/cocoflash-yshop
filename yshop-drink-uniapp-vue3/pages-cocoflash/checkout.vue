<template><view class="page"><view class="top" @tap="back">‹ 返回购物车</view><text class="title">确认订单</text><view v-if="error" class="error">{{ error }} <text v-if="!intent" @tap="load">重试</text></view><view v-if="intent" class="card warning"><text>上次提交正在确认，请继续查询原来的结果。</text><button :disabled="busy" @tap="retryIntent">继续确认原提交</button></view><view v-if="!intent" class="card"><text class="section">收货地址</text><picker v-if="addresses.length" :range="addressLabels" :value="addressIndex" :disabled="busy" @change="selectAddress"><view class="input">{{ addressLabels[addressIndex] || '请选择本人收货地址' }}</view></picker><text v-else class="hint">尚无收货地址，请先添加。</text><button size="mini" @tap="manageAddresses">管理收货地址</button><button size="mini" :disabled="busy || !addresses.length" @tap="refreshQuote">核对价格与库存</button></view><view v-if="quote" class="card"><text class="section">{{ roleName(quote.snapshot.role) }} · 已选 {{ quote.snapshot.boxes }} 盒</text><view v-for="line in quote.snapshot.lines" :key="line.skuId" class="line"><text>{{ line.displayName }} · {{ formatValues(line.values,line.dimensions) }}</text><text>{{ money(line.unitFen) }} × {{ line.boxes }} 盒 = {{ money(line.lineFen) }}</text><text v-if="!line.buyable" class="error">{{ line.reason || '暂不能购买' }}</text></view><text v-if="quote.snapshot.missingBoxes" class="warning">还差 {{ quote.snapshot.missingBoxes }} 盒才能达到批发门槛</text><text v-if="quote.snapshot.reason" class="warning">{{ quote.snapshot.reason }}</text><text>商品 {{ money(quote.snapshot.goodsFen) }}　运费 {{ money(quote.snapshot.freightFen) }}</text><text class="section">应付 {{ money(quote.snapshot.totalFen) }}</text><view v-if="needsConfirmation" class="warning"><text>报价已变化，请核对：</text><text v-for="(change,i) in changeNotes" :key="i">{{ change }}</text><button size="mini" :disabled="quoteError" @tap="acceptChange">我已确认新的报价</button></view><view v-if="quote.retailNotice?.policy === 'REQUIRED'" class="card"><text class="section">购买镜片前，请确认</text><text>{{ quote.retailNotice.text }}</text><label><checkbox :checked="lensAccepted" :disabled="busy" @tap="!busy && (lensAccepted=!lensAccepted)"/>我已阅读镜片拆封与退货提醒</label></view><text v-if="quote.retailNotice?.policy === 'UNKNOWN'" class="warning">商品类型尚未核实，请联系商家确认后再下单。</text><button class="primary" :disabled="!canSubmitQuote" @tap="submit">提交订单</button><text class="hint">提交后将核实库存；确认全部锁定前不会开放付款。</text></view><view v-if="order" class="card"><text class="section">订单 {{ order.orderNo }}</text><text>{{ orderReason(order) || orderStateText(order) }}</text><view v-for="line in (order.lines || [])" :key="line.skuId" class="line"><text>{{ line.displayName }} · {{ formatValues(line.values,line.dimensions) }}</text><text>{{ line.boxes }} 盒 <text v-if="line.unitFen != null">· {{ money(line.unitFen) }} / 盒</text></text><text v-if="line.reason" class="warning">{{ line.reason }}</text></view><text v-if="order.payDeadline" class="hint">付款截止：{{ order.payDeadline }}</text><text class="hint">请以订单实际状态为准。</text><button @tap="readOrder">刷新订单状态</button></view></view></template>
<script setup>
import { specification } from './after-sale-logic.mjs'
import { ref, computed } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import { call, token } from './buyer-api'
import { takeOwnAddress } from './address-selection'
import { cartScope, clearIntent, retainCancelledIntent, readCart, readIntent, writeIntent } from './cart-store'
import { selectedLines, validQuote, changes, noOrderCreated, noOrderResult, quoteMatchesSelection } from './cart-logic.mjs'
import { money } from '@/components/cocoflash/catalog-logic.mjs'
import { isOriginalOrder, orderReason, stateText, orderStateText } from './order-logic.mjs'
let loadedScope = '', loadGeneration = 0, quoteGeneration = 0, quoteAddress = '', quoteInFlight = false, submitInFlight = false
const quoteReady=ref(false), addresses=ref([]), addressIndex=ref(0), quote=ref(null), oldQuote=ref(null), needsConfirmation=ref(false), quoteError=ref(false), changeNotes=ref([]), lensAccepted=ref(false), error=ref(''), busy=ref(false), intent=ref(null), order=ref(null)
const addressLabels=computed(()=>addresses.value.map(a=>`${a.realName || ''} ${a.phone || ''} ${a.address || ''}${a.detail || ''}`))
const roleName=v=>({RETAIL:'消费者',STORE:'眼镜店',WHOLESALE:'批发商'})[v]||'当前身份'
const formatValues=specification
const canSubmitQuote=computed(() => !!token() && loadedScope===cartScope() && quoteReady.value && !quoteError.value && !busy.value && !intent.value && !!addresses.value[addressIndex.value] && String(addresses.value[addressIndex.value].id)===quoteAddress && quoteMatchesSelection(quote.value?.snapshot,selectedLines(readCart(),true)) && !!quote.value?.snapshot.canSubmit && !needsConfirmation.value && quote.value?.retailNotice?.policy!=='UNKNOWN' && (quote.value?.retailNotice?.policy!=='REQUIRED'||lensAccepted.value))
async function load(){
  if(submitInFlight && cartScope()===loadedScope)return
  const currentScope=cartScope(), attempt=++loadGeneration
  ++quoteGeneration; if(quoteInFlight){quoteInFlight=false;busy.value=false} quoteReady.value=false; lensAccepted.value=false
  const previousAddress=currentScope===loadedScope ? addresses.value[addressIndex.value]?.id : null
  if(currentScope!==loadedScope){loadedScope=currentScope;submitInFlight=false;quoteAddress='';addresses.value=[];addressIndex.value=0;quote.value=null;oldQuote.value=null;order.value=null;needsConfirmation.value=false;changeNotes.value=[];error.value='';busy.value=false}
  intent.value=readIntent()
  if(!token()){addresses.value=[];quote.value=null;oldQuote.value=null;order.value=null;error.value='请先登录';return}
  if(intent.value){if(intent.value.orderNo)await readOrder();return}
  quoteError.value=true;error.value=''
  try{
    const data=await call('/address/list?page=1&limit=100')
    if(attempt!==loadGeneration)return
    if(currentScope!==cartScope()){await load();return}
    if(!Array.isArray(data))throw new Error('地址列表返回异常')
    addresses.value=data
    const selected=takeOwnAddress() || previousAddress
    const chosen=data.findIndex(a=>String(a.id)===String(selected))
    addressIndex.value=chosen>=0?chosen:Math.max(0,data.findIndex(a=>a.isDefault===1))
    if(data.length)await refreshQuote()
    else error.value='请先添加收货地址，再核对价格与库存。'
  }catch(e){
    if(attempt!==loadGeneration)return
    if(currentScope!==cartScope()){await load();return}
    addresses.value=[];error.value=e.message || '地址读取失败，请重试';quoteReady.value=false;quoteError.value=true
  }
}
function selectAddress(e){if(loadedScope!==cartScope()||!token()){load();return}quoteReady.value=false;lensAccepted.value=false;addressIndex.value=Number(e.detail.value);refreshQuote()}
async function refreshQuote(){
  if(intent.value || !token() || !addresses.value[addressIndex.value]){quoteReady.value=false;return}
  const selection=selectedLines(readCart(),true)
  const lines=selectedLines(selection);if(!lines.length){error.value='请先选择商品';quoteReady.value=false;quote.value=null;return}
  const requestScope=cartScope(), requestAddress=addresses.value[addressIndex.value].id, attempt=++quoteGeneration, loadAttempt=loadGeneration
  quoteReady.value=false;quoteInFlight=true;busy.value=true;error.value='';quoteError.value=false;lensAccepted.value=false
  try{
    const previous=quote.value
    const result=await call('/order/cocoflash/quote','POST',{addressId:requestAddress,lines,previousQuoteId:previous?.quoteId||null})
    if(attempt!==quoteGeneration || loadAttempt!==loadGeneration)return
    if(requestScope!==cartScope()){await load();return}
    if(String(requestAddress)!==String(addresses.value[addressIndex.value]?.id))throw new Error('收货地址已变化，请重新核对')
    if(!validQuote(result) || !quoteMatchesSelection(result.snapshot,selection))throw new Error('选货已变化，请重新核对价格与库存')
    // The quote carries source IDs and values. Keep the matched local display names for rendering.
    const displayLines = result.snapshot.lines.map(line => {
      const saved = selection.find(item => String(item.skuId) === String(line.skuId))
      return saved.dimensions ? { ...line, dimensions:saved.dimensions } : line
    })
    const snapshot = {...result.snapshot,lines:displayLines}
    if (!quoteMatchesSelection(snapshot,selectedLines(readCart(),true))) throw new Error('选货已变化，请重新核对价格与库存')
    oldQuote.value=previous;lensAccepted.value=false
    quote.value={...result,snapshot}
    quoteAddress=String(requestAddress)
    changeNotes.value=previous ? changes(previous.snapshot,result.snapshot) : result.snapshot.lines.flatMap(now=>{const old=readCart().find(x=>String(x.skuId)===String(now.skuId));return old && old.unitFen!==now.unitFen ? [`${now.displayName}：${money(old.unitFen)} → ${money(now.unitFen)} / 盒`] : []})
    needsConfirmation.value=!!result.requiresConfirmation || changeNotes.value.length>0
    if(needsConfirmation.value&&!changeNotes.value.length)changeNotes.value=['价格、资格或购买条件发生变化，请核对当前报价。']
    quoteReady.value=true
  }catch(e){if(attempt!==quoteGeneration || loadAttempt!==loadGeneration)return;if(requestScope!==cartScope()){await load();return}error.value=e.message;quoteError.value=true;needsConfirmation.value=true;quoteReady.value=false}
  finally{if(attempt===quoteGeneration){quoteInFlight=false;busy.value=false}}
}
function acceptChange(){if(loadedScope!==cartScope()||!token()){load();return}if(quoteReady.value&&!quoteError.value) needsConfirmation.value=false}
function makeKey(){return 'cf-'+Date.now().toString(36)+'-'+Math.random().toString(36).slice(2)+Math.random().toString(36).slice(2)}
async function submit(){if(loadedScope!==cartScope()||!token()){await load();return}if(!quoteMatchesSelection(quote.value?.snapshot, selectedLines(readCart(),true))){error.value='选货已变化，请重新核对价格与库存';needsConfirmation.value=true;quoteReady.value=false;return}if(!canSubmitQuote.value){error.value='请重新核对收货地址、价格与库存';return} const existing=readIntent(); if(existing){intent.value=existing;return} const current={quoteId:quote.value.quoteId,submissionKey:makeKey(),orderNo:null,retailNoticeAccepted:quote.value.retailNotice?.policy==='REQUIRED' ? lensAccepted.value : null,retailNoticeVersion:quote.value.retailNotice?.policy==='REQUIRED' ? quote.value.retailNotice.version : null,cartSnapshot:selectedLines(readCart())};writeIntent(current);intent.value=current;await retryIntent()}
async function retryIntent(){if(loadedScope!==cartScope()||!token()){await load();return}if(!intent.value||busy.value)return;const requestScope=cartScope(), attempt=loadGeneration;submitInFlight=true;busy.value=true;error.value='';let changed=false;try{if(intent.value.orderNo){await readOrder();return}const result=await call('/order/cocoflash/submit','POST',{quoteId:intent.value.quoteId,submissionKey:intent.value.submissionKey,retailNoticeAccepted:intent.value.retailNoticeAccepted,retailNoticeVersion:intent.value.retailNoticeVersion});if(attempt!==loadGeneration||requestScope!==cartScope())return;const outcome=noOrderResult(result);if(outcome){clearIntent();intent.value=null;if(outcome==='changed'){changed=true;error.value='报价已变化，原提交未创建订单，请重新核对。'}else{error.value='下单暂未开放，未创建订单。您的选货已保留，请稍后再试。'}return}if(!isOriginalOrder(result))throw new Error('尚未收到订单号，请稍后继续确认');intent.value={...intent.value,orderNo:result.orderNo};writeIntent(intent.value);order.value=result;if(retainCancelledIntent(result)){intent.value=null;submitInFlight=false;busy.value=false;await load();if(requestScope===cartScope())uni.showToast({title:result.reason==='商品正在处理上一笔订单，请稍后重新下单'?'商品上一笔订单处理中，选货已保留':'原订单已取消，选货已保留',icon:'none'});return}openOriginal(result.orderNo)}catch(e){if(attempt===loadGeneration&&requestScope===cartScope())error.value=(e.message||'提交结果待确认')+'；请继续确认原提交。'}finally{if(attempt===loadGeneration){submitInFlight=false;busy.value=false;if(changed && requestScope===cartScope()){await load();needsConfirmation.value=true;if(!changeNotes.value.length)changeNotes.value=['原报价失效，请重新核对当前报价。']}else if(requestScope!==cartScope())await load()}}}
async function readOrder(){if(loadedScope!==cartScope()||!token()){await load();return}if(!intent.value?.orderNo)return;const requestScope=cartScope(), attempt=loadGeneration;try{const result=await call('/order/cocoflash/detail?orderNo='+encodeURIComponent(intent.value.orderNo));if(attempt!==loadGeneration)return;if(requestScope!==cartScope()){await load();return}if(!isOriginalOrder(result)||result.orderNo!==intent.value.orderNo)throw new Error('订单状态暂不可用');order.value=result;if(retainCancelledIntent(result)){intent.value=null;submitInFlight=false;busy.value=false;await load();if(requestScope===cartScope())uni.showToast({title:result.reason==='商品正在处理上一笔订单，请稍后重新下单'?'商品上一笔订单处理中，选货已保留':'原订单已取消，选货已保留',icon:'none'});return}openOriginal(result.orderNo)}catch(e){if(attempt!==loadGeneration)return;if(requestScope!==cartScope()){await load();return}error.value=e.message}}
function openOriginal(number){uni.redirectTo({url:'/pages-cocoflash/order-detail?orderNo='+encodeURIComponent(number)})}
function manageAddresses(){uni.navigateTo({url:'/pages-user/address/address?is_choose=1&scene=cocoflash'})}
function back(){uni.navigateBack()}
onShow(load)
</script>
<style scoped>.page{min-height:100vh;background:#f7f7fc;box-sizing:border-box;padding:calc(var(--status-bar-height) + 80rpx) 18px 36px;color:#292b50;display:flex;flex-direction:column;gap:14px}.top{margin:20px 0;color:#55519f}.title{font-size:22px;font-weight:700}.section{font-weight:700}.hint{font-size:13px;color:#868ba1}.card,.line{background:white;padding:18px;border-radius:14px;display:flex;flex-direction:column;gap:12px}.line{padding:10px 0;border-bottom:1px solid #e1ebe5}.input{border:1px solid #e1e1f0;border-radius:8px;padding:12px}.primary{background:#55519f;color:white;width:100%}.error,.warning{padding:10px;background:#fff1ef;color:#a63835}</style>
