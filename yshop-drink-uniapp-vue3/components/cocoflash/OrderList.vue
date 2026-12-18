<template>
  <view class="page">
    <view class="header">
      <view class="top">
        <view class="back" role="button" aria-label="返回我的" @tap="back"><OrderIcon name="left" color="#20253e" :size="22" /></view>
        我的订单
      </view>
      <template v-if="signed">
        <view class="search">
          <OrderIcon name="search" color="#687085" :size="18" />
          <input :value="query" placeholder="搜索商品名称、规格或订单号" maxlength="80" confirm-type="search" @input="search" @confirm="load" />
          <view v-if="query" class="clear" @tap="clearSearch"><OrderIcon name="close" color="#687085" :size="16" /></view>
        </view>
        <view class="bar">
          <scroll-view scroll-x class="tabs" :scroll-into-view="'tab-' + filter" :show-scrollbar="false">
            <view v-for="item in filters" :id="'tab-' + item.key" :key="item.key" class="tab" :class="{ chosen: filter === item.key }" @tap="select(item.key)">{{ item.label }}</view>
          </scroll-view>
          <view class="expand" aria-label="展开全部分类" role="button" @tap="expanded = true"><OrderIcon name="down" color="#535b72" :size="17" /></view>
        </view>
      </template>
    </view>
    <view class="content">
      <view v-if="!signed" class="message">登录后查看自己的订单。<view class="link" @tap="login">会员登录</view></view>
      <view v-else-if="error" class="message">{{ error }}<view class="link" @tap="load">重试</view></view>
      <view v-else-if="loading" class="message">正在读取订单…</view>
      <view v-else-if="!orders.length" class="message">
        <OrderIcon name="orders" color="#858ba0" :size="36" />
        {{ query ? '没找到匹配的订单' : '暂时没有这类订单' }}
        <view v-if="query || filter !== 'ALL'" class="link" @tap="reset">查看全部订单</view>
      </view>
      <template v-else>
        <OrderCard v-for="entry in orders" :key="entry.order.orderNo" :entry="entry" @open="open(entry)" />
        <view v-if="total > pageSize" class="pager">
          <view v-if="page > 1" class="link" @tap="turn(-1)">上一页</view>
          <text>第 {{ page }} 页 · 共 {{ total }} 单</text>
          <view v-if="page * pageSize < total" class="link" @tap="turn(1)">下一页</view>
        </view>
        <view v-else class="end">已显示全部结果</view>
      </template>
    </view>
    <view v-if="expanded" class="shade" @tap="expanded = false">
      <view class="sheet" @tap.stop>
        <view class="sheet-title">订单分类<view class="clear" aria-label="关闭" @tap="expanded = false"><OrderIcon name="close" /></view></view>
        <view class="options">
          <view v-for="item in filters" :key="item.key" class="option" :class="{ active: filter === item.key }" @tap="select(item.key)">{{ item.label }}</view>
        </view>
      </view>
    </view>
  </view>
</template>
<script setup>
import { ref, onUnmounted } from 'vue'
import { call, token } from '@/pages-cocoflash/buyer-api'
import { cartScope } from '@/pages-cocoflash/cart-store'
import { centerPath, filters, readCenter, takeFilter } from './order-center.mjs'
import OrderCard from './OrderCard.vue'
import OrderIcon from './OrderIcon.vue'
const pageSize = 20
const orders = ref([]), signed = ref(false), loading = ref(false), error = ref('')
const page = ref(1), total = ref(0), filter = ref('ALL'), query = ref(''), expanded = ref(false)
let generation = 0, priorScope, priorToken, timer
function current() { return priorScope === cartScope() && priorToken === token() }
function invalidate() {
  clearTimeout(timer)
  generation++
  orders.value = []
  total.value = 0
  error.value = ''
  loading.value = true
}
async function load() {
  invalidate()
  expanded.value = false
  const chosen = takeFilter(cartScope())
  if (!current() || chosen) {
    priorScope = cartScope()
    priorToken = token()
    page.value = 1
    filter.value = chosen || 'ALL'
    query.value = ''
  }
  signed.value = !!priorToken
  if (!signed.value) { loading.value = false; return }
  const attempt = generation
  try {
    const result = await call(centerPath(page.value, pageSize, filter.value, query.value))
    if (attempt !== generation) return
    if (!current()) return load()
    const data = readCenter(result, page.value, pageSize)
    if (!data.list.length && page.value > 1) {
      page.value = Math.max(1, Math.ceil(data.total / pageSize))
      return load()
    }
    orders.value = data.list
    total.value = data.total
  } catch (e) {
    if (attempt !== generation) return
    if (!current()) return load()
    error.value = e.message || '订单读取失败，请重试'
  } finally {
    if (attempt === generation) loading.value = false
  }
}
function select(key) {
  page.value = 1
  filter.value = key
  return load()
}
function reset() { query.value = ''; return select('ALL') }
function search(event) {
  if (!current()) return load()
  invalidate()
  query.value = event.detail.value
  page.value = 1
  timer = setTimeout(load, 300)
}
function clearSearch() { query.value = ''; return select(filter.value) }
function turn(step) {
  if (!current()) return load()
  if (loading.value || page.value + step < 1 || (page.value + step - 1) * pageSize >= total.value) return
  page.value += step
  uni.pageScrollTo({ scrollTop:0, duration:0 })
  return load()
}
function open(entry) {
  if (!current() || !signed.value) return load()
  if (orders.value.includes(entry)) uni.navigateTo({ url:'/pages-cocoflash/order-detail?orderNo=' + encodeURIComponent(entry.order.orderNo) })
}
function login() { uni.navigateTo({ url:'/pages-cocoflash/account' }) }
function back() { uni.switchTab({ url:'/pages/mine/mine' }) }
defineExpose({ load })
onUnmounted(() => { generation++; clearTimeout(timer) })
</script>
<style scoped>
.page {background:#f5f6fa;color:#20253e;min-height:100vh;font-size:14px}
.header {background:white;padding-top:var(--status-bar-height);position:sticky;top:0;z-index:2}
.top,.expand,.back,.message,.pager,.clear {display:flex;align-items:center;justify-content:center}
.top {height:46px;font-size:17px;font-weight:700;position:relative}
.back {position:absolute;left:2px;width:44px;height:44px}
.search,.bar,.sheet-title {display:flex;align-items:center}
.search {height:38px;margin:6px 14px 0;padding:0 4px 0 13px;border-radius:24px;background:#f5f6fa;gap:8px}
.search input {flex:1;min-width:0;font-size:13px}
.clear {width:34px;height:34px}
.tabs {width:0;flex:1;white-space:nowrap}
.tab {display:inline-block;padding:0 11px;position:relative;color:#535b72;line-height:47px}
.tab:first-child {padding-left:16px}
.chosen {color:#6745d9;font-weight:650}
.chosen::after {content:"";position:absolute;left:calc(50% - 11px);bottom:5px;width:22px;height:3px;border-radius:6px;background:currentColor}
.expand {width:38px;height:44px;box-shadow:-6px 0 10px -4px #eeeef6}
.content {padding:12px 12px calc(24px + env(safe-area-inset-bottom))}
.message,.pager,.end {color:#687085;gap:12px;text-align:center;font-size:13px}
.message {flex-direction:column;padding:66px 0}
.link,.option {padding:9px 16px;border-radius:24px;font-size:13px}
.link,.active {background:#f0edff;color:#5937c8}
.shade {position:fixed;z-index:5;top:0;bottom:0;left:0;right:0;background:rgba(21,20,47,.38);display:flex;align-items:flex-end}
.sheet {width:100%;padding:14px 18px calc(24px + env(safe-area-inset-bottom));background:white;border-radius:22px 22px 0 0}
.sheet-title {font-size:16px;font-weight:650;justify-content:space-between}
.options {display:grid;grid-template-columns:repeat(3,1fr);gap:10px;margin-top:12px}
.option {text-align:center;padding:9px 0;border:1px solid #e5e5ef}
</style>
