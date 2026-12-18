<template>
  <view class="page">
    <view class="top" @tap="back">‹ 返回</view><view class="title">{{ form.id ? '编辑地址' : '新增地址' }}</view>
    <view v-if="localError" class="error">{{ localError }}</view>
    <view class="card">
      <view class="field"><text>收货人</text><input v-model="form.realName" placeholder="请输入收货人" /></view>
      <view class="field"><text>联系方式</text><input v-model="form.phone" type="number" placeholder="请输入联系方式" /></view>
      <view class="field"><text>省市区和街道</text><input v-model="form.address" placeholder="请输入省市区和街道" /></view>
      <view class="field"><text>详细地址</text><input v-model="form.detail" placeholder="请输入门牌等详细地址" /></view>
      <view class="row"><text>设为默认地址</text><switch :checked="!!form.isDefault" color="#6864b6" @change="form.isDefault = $event.detail.value ? 1 : 0" /></view>
    </view>
    <button class="primary" :disabled="localBusy" @tap="save">保存地址</button><button class="secondary" @tap="back">取消</button>
  </view>
</template>
<script setup>
import { ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { call, token } from '@/pages-cocoflash/buyer-api'
import { cartScope } from '@/pages-cocoflash/cart-store'
import { selectOwnAddress } from '@/pages-cocoflash/address-selection'
const localError=ref(''), localBusy=ref(false)
let editingScope='', returnToCheckout=false, formGeneration=0
const blankForm=()=>({realName:'',isDefault:0,phone:'',address:'',detail:'',latitude:'',longitude:''})
const form=ref(blankForm())
onLoad(async option => {
  editingScope=cartScope();const attempt=++formGeneration;returnToCheckout=option?.returnToCheckout==='1'
  if (!token()) { localError.value='请先登录后管理收货地址'; return }
  if (!option?.id) return
  const scope=editingScope
  try {
    const data=await call('/address/list?page=1&limit=100')
    if(attempt!==formGeneration)return
    if(scope!==cartScope()){if(editingScope===scope){editingScope=cartScope();form.value=blankForm();localError.value='账号已变化，请重新填写地址'}return}
    const own=Array.isArray(data) && data.find(item=>String(item.id)===String(option.id))
    if(!own) throw new Error('地址不存在，请返回重试')
    form.value={...own}
  } catch(e) { if(attempt!==formGeneration)return;if(scope===cartScope()) localError.value=e.message || '地址读取失败，请重试';else if(editingScope===scope){editingScope=cartScope();form.value=blankForm();localError.value='账号已变化，请重新填写地址'} }
})
onShow(() => { if(editingScope && editingScope!==cartScope()){formGeneration++;editingScope=cartScope();localBusy.value=false;form.value=blankForm();localError.value='账号已变化，请重新填写地址'} })
async function save() {
  localError.value=''
  if(!token()){localError.value='请先登录后管理收货地址';return}
  if(editingScope!==cartScope()){form.value=blankForm();editingScope=cartScope();localError.value='账号已变化，请重新填写地址';return}
  if(!form.value.realName?.trim() || !form.value.phone?.trim() || !form.value.address?.trim() || !form.value.detail?.trim()){localError.value='请填写收货人、联系方式、地区街道和详细地址';return}
  const scope=cartScope(), attempt=++formGeneration;localBusy.value=true
  try { const savedId=await call('/address/addAndEdit','POST',form.value); if(attempt!==formGeneration)return;if(scope!==cartScope()){form.value=blankForm();editingScope=cartScope();localError.value='账号已变化，请重新填写地址';return} if(returnToCheckout){if(savedId == null || !/^[1-9][0-9]*$/.test(String(savedId)))throw new Error('保存结果待核对，请返回地址列表');selectOwnAddress(savedId);uni.navigateBack({delta:2})}else uni.navigateBack() }
  catch(e){if(attempt!==formGeneration)return;if(scope===cartScope())localError.value=e.message || '保存失败，请重试';else{form.value=blankForm();editingScope=cartScope();localError.value='账号已变化，请重新填写地址'}}
  finally{if(attempt===formGeneration)localBusy.value=false}
}
function back(){uni.navigateBack(returnToCheckout ? {delta:2} : {})}
</script>
<style scoped>
.page{min-height:100vh;box-sizing:border-box;padding:calc(var(--status-bar-height) + 80rpx) 30rpx 50rpx;background:#f7f7fc;color:#292b50}.top{color:#6964ae;font-size:25rpx}.title{font-size:40rpx;font-weight:800;margin:22rpx 0}.card{padding:12rpx 28rpx;background:white;border-radius:22rpx}.field{display:flex;flex-direction:column;gap:12rpx;padding:22rpx 0;border-bottom:1px solid #eeeef6;font-size:25rpx;font-weight:600}.field input{height:65rpx;font-size:27rpx;font-weight:400}.row{display:flex;align-items:center;justify-content:space-between;padding:22rpx 0;font-size:25rpx}.primary,.secondary{border-radius:40rpx;font-size:27rpx;margin-top:22rpx}.primary{background:#4c4a91;color:white}.secondary{background:#edecf8;color:#55518e}.error{padding:18rpx;background:#fff1ef;color:#a63835;border-radius:12rpx;margin-bottom:16rpx}
</style>
