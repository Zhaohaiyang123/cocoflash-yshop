<template>
  <view class="page">
    <view class="top">{{ signed ? '我的' : '我的账户' }}</view>
    <view v-if="!signed" class="card welcome">
      <text class="eyebrow">COCOFLASH MEMBER</text>
      <text class="title">欢迎来到可可闪电</text>
      <text class="hint">登录后查看自己的订单、收货地址与进货资格。访客选货会保留，由您决定是否转入账号。</text>
      <text v-if="error" class="error">{{ error }}</text>
      <template v-if="local">
        <button v-if="!showLogin" class="primary" @tap="showLogin = true">本机体验登录</button>
        <template v-else>
          <input v-model="mobile" type="number" placeholder="本机测试手机号" />
          <input v-model="password" password placeholder="本机测试密码" />
          <button class="primary" :disabled="busy" @tap="doLogin">登录本机体验</button>
          <text class="hint">此入口仅用于本机测试。</text>
        </template>
      </template>
      <button v-else-if="wechatAvailable" class="primary" open-type="getPhoneNumber" :disabled="busy" @getphonenumber="onPhone">微信授权手机号登录</button>
      <text v-else class="hint">登录服务暂未配置，请稍后再试。</text>
      <button class="secondary" @tap="goBack">先逛逛</button>
    </view>
    <template v-else>
      <view class="row profile">
        <OrderIcon name="avatar" :size="60" />
        <view class="member">
          <view class="title">{{ local ? '本机体验会员' : '微信会员' }}</view>
          <text class="hint">当前身份：{{ identity }}</text>
        </view>
        <text class="link" @tap="logout">退出登录</text>
      </view>
      <MyOrders ref="recent" @session-change="refresh">
        <view class="card links">
          <view class="link-row" @tap="openAddresses">
            <OrderIcon name="pin" /><text class="member">管理地址</text><text>收货地址 ›</text>
          </view>
          <view class="link-row" @tap="openQualification">
            <OrderIcon name="mine" /><text class="member">管理身份</text><text>{{ action }} ›</text>
          </view>
          <view v-if="summary || validUntil" class="progress" @tap="openQualification">
            <view class="hint">进货资格与审核进度 · {{ summary }}</view>
            <view v-if="validUntil" class="hint">资格有效期至 {{ validUntil }}</view>
          </view>
          <text v-if="error" class="error">{{ error }}</text>
        </view>
      </MyOrders>
    </template>
  </view>
</template>
<script setup>
import { ref, onMounted } from 'vue'
import MyOrders from '@/components/cocoflash/MyOrders.vue'
import OrderIcon from '@/components/cocoflash/OrderIcon.vue'
import { onShow } from '@dcloudio/uni-app'
import { catalogApiBase } from '@/components/cocoflash/mode'
import { localApiOrigin, isLocalApi } from '@/components/cocoflash/catalog-logic.mjs'
import { call, clearSession, login, token, wechatLogin } from './buyer-api'
const local = isLocalApi(catalogApiBase)
const wechatAvailable = !!localApiOrigin(catalogApiBase) && !local
const signed = ref(false), showLogin = ref(false), mobile = ref(''), password = ref(''), error = ref(''), busy = ref(false), summary = ref(''), action = ref('申请进货资格'), identity = ref('身份待核实'), validUntil = ref('')
const recent = ref(null)
let generation = 0
async function refresh() {
  const attempt = ++generation, access = token()
  signed.value = !!access
  summary.value = ''
  identity.value = '身份待核实'
  validUntil.value = ''
  action.value = '申请进货资格'
  error.value = ''
  if (!access) return
  recent.value?.load()
  try {
    const a = await call('/member/cocoflash/application/mine')
    const effective = await call('/member/cocoflash/buyer')
    if (attempt !== generation) return
    if (token() !== access) { await refresh(); return }
    identity.value = ({RETAIL:'消费者',STORE:'眼镜店',WHOLESALE:'批发商'})[effective?.role] || '身份待核实'
    validUntil.value = effective?.validUntil || ''
    const state = effective?.state || a?.state
    summary.value = ({ PENDING:'申请已提交，工作人员正在核对。', NEEDS:'请查看补充原因并重新提交。', APPROVED:'进货资格已通过。', EXPIRED:'资格已过期，请更新资料。', SUSPENDED:'资格已暂停，请联系工作人员。' })[state] || '您可以申请眼镜店或批发进货资格。'
    action.value = state === 'EXPIRED' ? '申请续期' : state === 'NEEDS' ? '查看原因并补充' : state ? '查看审核进度' : '申请进货资格'
  } catch (e) { if (attempt !== generation) return; if (token() !== access) { await refresh(); return } error.value = e.message }
}
function returnAfterLogin() { if (getCurrentPages().length > 1) uni.navigateBack() }
async function doLogin() {
  error.value = ''
  if (!local || !mobile.value || !password.value) { error.value = '请填写本机测试手机号和密码'; return }
  busy.value = true
  try { await login(mobile.value, password.value); password.value = ''; await refresh(); returnAfterLogin() }
  catch (e) { password.value = ''; error.value = e.message || '登录失败，请重试' }
  finally { busy.value = false }
}
async function onPhone(event) {
  if (!wechatAvailable || busy.value) return
  const phoneCode = event?.detail?.code
  if (!phoneCode) { error.value = '未授权手机号，您仍可继续浏览。'; return }
  busy.value = true; error.value = ''
  try {
    const result = await new Promise((resolve, reject) => uni.login({ provider:'weixin', success:resolve, fail:reject }))
    if (!result?.code) throw new Error('微信登录未完成，请重试')
    await wechatLogin(phoneCode, result.code)
    await refresh(); returnAfterLogin()
  } catch (e) { error.value = e.message || '微信授权未完成，请重试' }
  finally { busy.value = false }
}
function logout() { generation++; clearSession(); mobile.value=''; password.value=''; showLogin.value=false; refresh() }
function openQualification() { uni.navigateTo({ url:'/pages-cocoflash/qualification' }) }
function openAddresses() { uni.navigateTo({ url:'/pages-user/address/address' }) }
function goBack() { if (getCurrentPages().length > 1) uni.navigateBack(); else uni.switchTab({ url:'/pages/menu/menu' }) }
defineExpose({ refresh })
onShow(refresh); onMounted(refresh)
</script>
<style scoped>
.page{min-height:100vh;box-sizing:border-box;background:linear-gradient(#ede9ff,transparent 300px),#f5f6fa;padding:calc(var(--status-bar-height) + 90rpx) 12px 30px;color:#20253e}
.top{position:absolute;left:0;right:0;top:var(--status-bar-height);background:white;line-height:90rpx;font-size:17px;font-weight:700;text-align:center}
.profile{padding:24px 6px}
.member{flex:1}
.card.links{padding:4px 16px;border:0;border-radius:18px;gap:0}
.links .link-row{padding:14px 0;font-size:14px}
.progress{padding:8px 0}
.card{background:white;border:1px solid #eeeeF7;border-radius:24rpx;padding:32rpx;margin-bottom:22rpx;display:flex;flex-direction:column;gap:20rpx;box-shadow:0 8rpx 30rpx rgba(42,43,84,.04)}.welcome{padding:42rpx 32rpx}.title{font-size:38rpx;font-weight:800;line-height:1.4}.eyebrow{font-size:19rpx;letter-spacing:3rpx;color:#8983c5}.identity{font-weight:700;color:#5d59a4;font-size:25rpx}.hint{font-size:25rpx;color:#80859b;line-height:1.7}.row,.link-row{display:flex;justify-content:space-between;align-items:center;gap:16rpx}.link,.link-row text:last-child{color:#6d68b4;font-size:24rpx}.link-row{padding:20rpx 0;border-bottom:1px solid #f0f0f7;font-size:27rpx}.link-row:last-child{border:0}input{border:1px solid #e3e3f1;border-radius:14rpx;padding:20rpx;font-size:26rpx}.primary,.secondary{width:100%;border-radius:40rpx;font-size:27rpx}.primary{background:#4c4a91;color:white}.secondary{background:#f2f1fa;color:#55518e}.error{color:#a63835;background:#fff1ef;padding:18rpx;border-radius:12rpx;font-size:24rpx}
</style>
