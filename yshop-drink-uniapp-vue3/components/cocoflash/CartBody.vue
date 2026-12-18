<template>
  <view class="page" :class="{ embedded }">
    <view v-if="!embedded" class="top" @tap="back">‹ 继续选购</view><view class="heading"><view><text class="eyebrow">YOUR SELECTION</text><view class="title">购物车</view></view><view><text class="link" @tap="refresh">重新核对库存</text><button v-if="embedded" size="mini" class="sheet-close" @tap="back">×</button></view></view>
    <text class="hint">商品价格和库存以结账时的最新核对结果为准。</text>
    <view v-if="guestAvailable" class="notice"><text>本设备有访客选货，可转入当前账号。</text><button size="mini" @tap="confirmGuest">选择是否转入</button></view>
    <view v-if="error" class="error">{{ error }} <text @tap="refresh">重试</text></view>
    <view v-if="cartQuote?.snapshot.missingBoxes" class="warning">还差 {{ cartQuote.snapshot.missingBoxes }} 盒才能达到批发门槛</view>
    <view v-if="cartQuote?.snapshot.reason" class="warning">{{ cartQuote.snapshot.reason }}</view>
    <view v-if="!lines.length" class="empty">购物车还是空的<text class="link" @tap="back">去看看商品 →</text></view>
    <view v-for="line in decorated" :key="line.skuId" class="card">
      <view class="item">
        <checkbox :checked="line.selected && !line.selectionReview" :disabled="!!line.selectionReview" color="#625fb0" @tap="toggle(line.skuId)" />
        <image v-if="line.image" :src="line.image" mode="aspectFill" class="photo" />
        <view v-else class="photo placeholder">图片待补充</view>
        <view class="item-main"><view class="row"><text class="name">{{ line.displayName }}</text><text class="link" @tap="remove(line.skuId)">移除</text></view><text class="hint">{{ formatValues(line.values,line.dimensions) }}</text><text class="amount">{{ loading ? '核对中…' : money(line.quoted ? line.quoted.unitFen : line.current?.priceFen) + ' / 盒' }}</text></view>
      </view>
      <view v-if="line.selectionReview" class="warning">
        同一规格的选货状态不同，暂不计入报价。原先已选 {{ line.selectionReview.selectedBoxes }} 盒、未选 {{ line.selectionReview.unselectedBoxes }} 盒<text v-if="line.selectionReview.unknownBoxes">、待确认 {{ line.selectionReview.unknownBoxes }} 盒</text>。请确认这 {{ line.boxes }} 盒如何选择。
        <view class="review-actions"><button size="mini" @tap="resolveReview(line.skuId,true)">全部选中</button><button size="mini" @tap="resolveReview(line.skuId,false)">全部暂不选</button></view>
      </view>
      <view v-if="loading" class="hint">正在核对商品资料…</view><view v-else-if="line.problem" class="warning">{{ line.problem }}，已选 {{ line.boxes }} 盒。请调整盒数、移除或重新核对库存。</view>
      <view class="quantity"><text>盒数</text><view class="step"><button size="mini" :disabled="!!line.selectionReview" @tap="change(line.skuId,line.boxes-1)">−</button><input type="number" :disabled="!!line.selectionReview" :value="line.boxes" @blur="change(line.skuId,Number($event.detail.value))"/><button size="mini" :disabled="!!line.selectionReview" @tap="change(line.skuId,line.boxes+1)">＋</button></view></view>
    </view>
    <view v-if="lines.length" class="summary"><view class="row"><text>已选 {{ selectedCount }} 盒</text><text class="amount">{{ loading ? '核对中…' : estimate == null ? '合计待核对' : money(estimate) }}</text></view><text class="hint">{{ cartQuote ? roleName(cartQuote.snapshot.role) + ' · 商品参考合计' : cartQuoteMessage }}</text><button class="primary" :disabled="!canReview" @tap="checkout">去核对订单</button></view>
  </view>
</template>
<script setup>
import { specification } from '@/pages-cocoflash/after-sale-logic.mjs'
import { ref, computed, onMounted } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import { call, token } from '@/pages-cocoflash/buyer-api'
import { catalogApiBase } from '@/components/cocoflash/mode'
import { cartScope, readCart, writeCart, readGuestCart, importGuestCart, readBlocked, reconcileBlockedQuote } from '@/pages-cocoflash/cart-store'
import { setBoxes, selectedLines, validQuote, resolveSelection, sameCartSelection, quoteMatchesSelection } from '@/pages-cocoflash/cart-logic.mjs'
import { money, availability, catalogImageUrl, customerProduct, selectedSku } from '@/components/cocoflash/catalog-logic.mjs'
const props=defineProps({embedded:{type:Boolean,default:false}})
const embedded=props.embedded
const emit=defineEmits(['close','changed'])
const lines=ref([]), products=ref([]), blocked=ref({}), error=ref(''), loading=ref(false), guestAvailable=ref(false), cartQuote=ref(null), cartQuoteMessage=ref('登录后核对购买身份和门槛')
let quoteGeneration=0, loadGeneration=0, activeScope=''
const roleName=v=>({RETAIL:'消费者',STORE:'眼镜店',WHOLESALE:'批发商'})[v]||'当前身份'
const selectedCount=computed(()=>lines.value.filter(x=>x.selected === true && !x.selectionReview).reduce((n,x)=>n+x.boxes,0))
const decorated=computed(()=>lines.value.map(line=>{
  let current=null, dimensions=line.dimensions || [], image='', changed=false
  for (const product of products.value) {
    for (const sku of product.skus || []) {
      if (String(sku.id) !== String(line.skuId)) continue
      const mapped = {productId:sku.originalProductId ?? product.id, values:sku.values, dimensions:product.dimensions}
      if (current || ((line.dimensions || sku.originalProductId != null) &&
          (!sameCartSelection(line, mapped) || selectedSku(product, line.values || {}) !== sku))) {
        changed=true
        continue
      }
      current=sku
      dimensions=product.dimensions || []
      image=catalogImageUrl(catalogApiBase,product.image)
    }
  }
  const quoted=cartQuote.value?.snapshot.lines.find(x=>String(x.skuId)===String(line.skuId))
  if (quoted && line.dimensions && !quoteMatchesSelection({lines:[quoted]}, [line])) changed=true
  const problem=changed ? '商品规格已变化，请移除后重新选择' : blocked.value[String(line.skuId)] || (quoted && !quoted.buyable ? quoted.reason || '暂不能购买' : !current ? '商品资料暂不可用，请重新核对' : availability(current) || (line.boxes>current.availableBoxes?'库存不足，请减少盒数':''))
  return {...line,current:changed ? null : current,dimensions,image,quoted:changed ? null : quoted,problem,changed}
}))
const estimate=computed(()=>{const selected=decorated.value.filter(x=>x.selected === true && !x.selectionReview);if(!selected.length)return 0;let total=0;for(const line of selected){const amount=line.quoted ? line.quoted.unitFen : line.current?.priceFen;if(!Number.isSafeInteger(amount)||amount<0)return null;total+=amount*line.boxes;if(!Number.isSafeInteger(total))return null}return total})
const canReview=computed(()=>selectedCount.value>0 && !loading.value && !decorated.value.some(x=>x.selected === true && !x.selectionReview && x.problem))
function formatValues(values,dimensions){return specification(values,dimensions)}
async function refresh(){
  const ownScope=cartScope(), attempt=++loadGeneration;activeScope=ownScope; ++quoteGeneration
  lines.value=readCart();blocked.value=readBlocked();products.value=[];cartQuote.value=null;cartQuoteMessage.value='正在核对商品资料…';guestAvailable.value=!!token() && readGuestCart().length>0;loading.value=true;error.value=''
  try{const result=await call('/product/cocoflash/catalog','GET',undefined,!!token());if(attempt!==loadGeneration)return;if(ownScope!==cartScope()){await refresh();return}if(!Array.isArray(result))throw new Error('商品资料返回异常');products.value=result.map(customerProduct)}
  catch(e){if(attempt!==loadGeneration)return;if(ownScope!==cartScope()){await refresh();return}error.value=e.message}
  finally{if(attempt===loadGeneration)loading.value=false}
  if(ownScope===cartScope()&&attempt===loadGeneration)await refreshCartQuote()
}
async function refreshCartQuote(){
  const generation=++quoteGeneration, ownScope=cartScope(), selected=selectedLines(lines.value);cartQuote.value=null
  if(!token()){cartQuoteMessage.value='登录后核对购买身份和门槛';return}
  if(!selected.length){cartQuoteMessage.value='请选择商品';return}
  if(decorated.value.some(x=>x.selected && !x.selectionReview && x.changed)){cartQuoteMessage.value='请重新选择已变化的商品规格';return}
  cartQuoteMessage.value='正在核对身份和购买条件…'
  try{
    const list=await call('/address/list?page=1&limit=100');if(generation!==quoteGeneration)return;if(ownScope!==cartScope()){await refresh();return}
    if(!Array.isArray(list)||!list.length){cartQuoteMessage.value='添加收货地址后核对购买条件';return}
    const address=list.find(a=>a.isDefault===1)||list[0]
    const result=await call('/order/cocoflash/quote','POST',{addressId:address.id,lines:selected})
    if(generation!==quoteGeneration)return;if(ownScope!==cartScope()){await refresh();return}
    if(!validQuote(result))throw new Error('报价返回不完整')
    reconcileBlockedQuote(result,selected);blocked.value=readBlocked();cartQuote.value=result;cartQuoteMessage.value=''
  }catch(e){if(generation!==quoteGeneration)return;if(ownScope!==cartScope()){await refresh();return}cartQuoteMessage.value=e.message||'购买条件暂不可用'}
}
function currentScope(){if(activeScope!==cartScope()){refresh();return false}return true}
function save(){writeCart(lines.value);emit('changed');refreshCartQuote()}
function toggle(id){if(!currentScope())return;if(lines.value.find(x=>String(x.skuId)===String(id))?.selectionReview){error.value='请先确认这件商品的选择状态';return}lines.value=lines.value.map(x=>String(x.skuId)===String(id)?{...x,selected:!x.selected}:x);save()}
function remove(id){if(!currentScope())return;lines.value=lines.value.filter(x=>String(x.skuId)!==String(id));save()}
function change(id,amount){if(!currentScope())return;if(lines.value.find(x=>String(x.skuId)===String(id))?.selectionReview){error.value='请先确认这件商品的选择状态';return}try{if(amount===0){remove(id);error.value='';return}lines.value=setBoxes(lines.value,id,amount);save();error.value=''}catch(e){error.value=e.message}}
function resolveReview(id,selected){if(!currentScope())return;try{lines.value=lines.value.map(x=>String(x.skuId)===String(id)?resolveSelection(x,selected):x);error.value='';save()}catch(e){error.value=e.message}}
function confirmGuest(){if(!currentScope())return;const scope=cartScope(), attempt=loadGeneration;uni.showModal({title:'转入访客选货',content:'将本设备访客购物车加入当前账号吗？取消会保留访客选货。',success:r=>{if(attempt!==loadGeneration)return;if(scope!==cartScope()){refresh();return}if(!r.confirm)return;try{lines.value=importGuestCart();blocked.value=readBlocked();guestAvailable.value=readGuestCart().length>0;error.value='';refreshCartQuote()}catch(e){lines.value=readCart();blocked.value=readBlocked();guestAvailable.value=readGuestCart().length>0;error.value=e.message;refreshCartQuote()}}})}
function checkout(){if(!currentScope())return;if(!canReview.value)return;if(!token()){uni.navigateTo({url:'/pages-cocoflash/account'});return}uni.navigateTo({url:'/pages-cocoflash/checkout'})}
function back(){if(props.embedded){emit('close');return}uni.switchTab({url:'/pages/menu/menu'})}
onShow(()=>{if(!props.embedded)refresh()})
onMounted(()=>{if(props.embedded)refresh()})
defineExpose({refresh})
</script>
<style scoped>
.page{min-height:100vh;box-sizing:border-box;background:#f7f7fc;padding:calc(var(--status-bar-height) + 80rpx) 28rpx 52rpx;color:#292b50}.top,.link{color:#6964ae;font-size:24rpx}.heading,.row,.quantity,.item{display:flex;align-items:center;justify-content:space-between;gap:14rpx}.heading{margin:25rpx 0 14rpx}.title{font-size:40rpx;font-weight:800}.eyebrow{font-size:19rpx;letter-spacing:3rpx;color:#9390c1}.hint{font-size:23rpx;color:#898da1;line-height:1.6}.card,.summary,.empty,.notice{background:#fff;border:1px solid #eeeef6;border-radius:22rpx;padding:24rpx;margin-top:18rpx}.item{align-items:flex-start}.item-main{flex:1;min-width:0;display:flex;flex-direction:column;gap:8rpx}.name{font-weight:700;font-size:27rpx;overflow-wrap:anywhere}.photo{width:130rpx;height:130rpx;border-radius:15rpx;flex-shrink:0;background:#f0eff8}.placeholder{display:flex;align-items:center;justify-content:center;font-size:19rpx;color:#9494a8}.amount{color:#373465;font-weight:800;font-size:26rpx}.quantity{margin-top:18rpx;font-size:24rpx}.review-actions{display:flex;flex-wrap:wrap;gap:12rpx;margin-top:12rpx}.review-actions button{margin:0;color:#55518e;background:#f0effa}.step{display:flex;align-items:center}.step button{margin:0;background:#f0effa;color:#5f5ba5;line-height:2}.step input{width:75rpx;text-align:center;font-size:25rpx}.summary{display:flex;flex-direction:column;gap:14rpx}.primary{width:100%;background:#4c4a91;color:white;border-radius:40rpx;font-size:27rpx}.primary[disabled]{background:#d9d9e8;color:#89899e}.warning,.error{padding:16rpx;margin-top:14rpx;border-radius:12rpx;background:#fff1ef;color:#a63835;font-size:23rpx}.empty{display:flex;flex-direction:column;gap:16rpx;text-align:center;color:#8a8da0;padding:60rpx}.notice{font-size:24rpx;color:#555779}.notice button{margin-top:12rpx;color:#625fae;background:#f0effa}
.embedded{padding:20rpx 24rpx 200rpx;min-height:0}.embedded .heading{margin:0 0 12rpx}.embedded .eyebrow{display:none}.embedded .title{font-size:34rpx}.embedded .sheet-close{display:inline-block;margin-left:20rpx;border-radius:50%;background:#f3f1fa;color:#5f5ba5}.embedded .summary{position:sticky;bottom:0;z-index:2;box-shadow:0 -6rpx 20rpx #24203912;margin-bottom:-200rpx}.embedded .empty{padding:50rpx 0}</style>
