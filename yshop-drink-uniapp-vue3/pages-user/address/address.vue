<template>
  <view class="page">
    <view class="top" @tap="back">‹ 返回</view><view class="title">收货地址</view>
    <view v-if="localError" class="error">{{ localError }} <text @tap="init">重试</text></view>
    <view v-if="!localAddresses.length && !localError" class="card hint">还没有收货地址，请添加。</view>
    <view v-for="address in localAddresses" :key="address.id" class="card" @tap="chooseAddress(address)">
      <view class="row"><text class="name">{{ address.realName }}　{{ address.phone }}</text><text v-if="address.isDefault" class="badge">默认</text></view>
      <text>{{ address.address }} {{ address.detail }}</text>
      <view class="row actions"><text @tap.stop="edit(address.id)">编辑</text><text @tap.stop="remove(address.id)">删除</text></view>
    </view>
    <button class="primary" @tap="add">新增地址</button>
  </view>
</template>
<script setup>
import { ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { call, token } from '@/pages-cocoflash/buyer-api'
import { cartScope } from '@/pages-cocoflash/cart-store'
import { selectOwnAddress } from '@/pages-cocoflash/address-selection'
const localAddresses = ref([]), localError = ref('')
const isChoose = ref(false)
let generation = 0, activeScope = ''
onLoad(options => { isChoose.value = !!options?.is_choose })
onShow(init)
async function init() {
  const scope = cartScope(), attempt = ++generation
  activeScope = scope
  localAddresses.value = []; localError.value = ''
  if (!token()) { localError.value = '请先登录后管理收货地址'; return }
  try {
    const data = await call('/address/list?page=1&limit=100')
    if (attempt !== generation) return
    if (scope !== cartScope()) { await init(); return }
    if (!Array.isArray(data)) throw new Error('地址列表返回异常')
    localAddresses.value = data
  } catch (e) { if (attempt !== generation) return; if (scope !== cartScope()) { await init(); return } localError.value = e.message || '地址读取失败，请重试' }
}
function ensureScope() { if(activeScope!==cartScope()){init();return false}return true }
function add() { if (!ensureScope()) return; if (!token()) { localError.value='请先登录后管理收货地址'; return } uni.navigateTo({url:'/pages-user/address/add'+(isChoose.value?'?returnToCheckout=1':'')}) }
function edit(id) { if (!ensureScope()) return; uni.navigateTo({url:'/pages-user/address/add?id='+encodeURIComponent(id)+(isChoose.value?'&returnToCheckout=1':'')}) }
function remove(id) {
  if (!ensureScope()) return
  const scope=cartScope(), attempt=generation
  uni.showModal({title:'删除地址', content:'确定删除这个地址吗？', success:async result => {
    if (attempt !== generation) return
    if (scope !== cartScope()) { await init(); return }
    if (!result.confirm) return
    try { await call('/address/del/'+encodeURIComponent(id),'POST'); if(attempt===generation) await init() }
    catch(e) { if(attempt!==generation)return;if(scope!==cartScope()){await init();return}localError.value=e.message || '删除失败，请重试' }
  }})
}
function chooseAddress(address) {
  if (!ensureScope()) return
  if (!token()) { localError.value='请先登录后选择地址'; return }
  if (!isChoose.value) return
  selectOwnAddress(address.id); uni.navigateBack()
}
function back() { uni.navigateBack() }
</script>
<style scoped>
.page{min-height:100vh;box-sizing:border-box;padding:calc(var(--status-bar-height) + 80rpx) 30rpx 50rpx;background:#f7f7fc;color:#292b50}.top{color:#6964ae;font-size:25rpx}.title{font-size:40rpx;font-weight:800;margin:22rpx 0}.card{display:flex;flex-direction:column;gap:14rpx;padding:28rpx;background:white;border-radius:22rpx;margin-bottom:18rpx;font-size:25rpx;line-height:1.5}.row{display:flex;align-items:center;justify-content:space-between;gap:12rpx}.name{font-weight:700}.badge{font-size:20rpx;color:#6d68b4;background:#f0effa;padding:4rpx 14rpx;border-radius:20rpx}.actions{justify-content:flex-end;gap:35rpx;border-top:1px solid #eeeef6;padding-top:16rpx;color:#6964ae}.hint{color:#858a9e}.primary{margin-top:25rpx;background:#4c4a91;color:white;border-radius:40rpx;font-size:27rpx}.error{padding:18rpx;background:#fff1ef;color:#a63835;border-radius:12rpx}
</style>
