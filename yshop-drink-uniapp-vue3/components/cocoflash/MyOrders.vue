<template>
  <view class="panel">
    <view class="row" @tap="jump('ALL')"><text class="title">我的订单</text><text class="muted">全部订单 ›</text></view>
    <view class="shortcuts">
      <view v-for="item in shortcuts" :key="item.key" class="shortcut" @tap="jump(item.key)">
        <view class="symbol"><OrderIcon :name="item.icon" :size="26" />
          <text v-if="counts[item.key]" class="badge">{{ counts[item.key] > 99 ? '99+' : counts[item.key] }}</text>
        </view>
        <text>{{ item.label }}</text>
      </view>
    </view>
  </view>
  <slot />
  <view class="title recent">最近订单</view>
  <view v-if="error" class="muted" @tap="load">{{ error }} · 点此重试</view>
  <view v-else-if="loading" class="muted">正在读取订单…</view>
  <view v-else-if="!entries.length" class="muted">还没有订单，去选购商品吧。</view>
  <OrderCard v-for="entry in entries" :key="entry.order.orderNo" :entry="entry" @open="open(entry)" />
</template>
<script setup>
import { ref, onMounted, onUnmounted } from 'vue'
import { call, token } from '@/pages-cocoflash/buyer-api'
import { cartScope } from '@/pages-cocoflash/cart-store'
import { centerPath, filters, readCenter, switchOrders } from './order-center.mjs'
import OrderIcon from './OrderIcon.vue'
import OrderCard from './OrderCard.vue'
const emit = defineEmits(['session-change'])
const shortcuts = filters.slice(1,6)
const entries = ref([]), counts = ref({}), error = ref(''), loading = ref(false)
let generation = 0, scope, access
function current() {
  if (access && access === token() && scope === cartScope()) return true
  entries.value = []
  counts.value = {}
  emit('session-change')
  return false
}
async function load() {
  const attempt = ++generation
  scope = cartScope()
  access = token()
  entries.value = []
  counts.value = {}
  error.value = ''
  if (!access) return
  loading.value = true
  try {
    const result = await call(centerPath(1, 2, 'ALL', ''))
    if (attempt !== generation || !current()) return
    const data = readCenter(result, 1, 2)
    entries.value = data.list
    counts.value = data.counts
  } catch (e) {
    if (attempt === generation && current()) error.value = e.message || '订单读取失败'
  } finally {
    if (attempt === generation) loading.value = false
  }
}
function open(entry) {
  if (current() && entries.value.includes(entry)) uni.navigateTo({ url:'/pages-cocoflash/order-detail?orderNo=' + encodeURIComponent(entry.order.orderNo) })
}
function jump(key) { if (current()) switchOrders({ switchTab: options => uni.switchTab(options) }, scope, key) }
defineExpose({ load })
onMounted(load)
onUnmounted(() => { generation++ })
</script>
<style scoped>
.panel {padding:16px;background:white;border-radius:18px;margin-bottom:11px;box-shadow:0 2px 6px #242b5310}
.row {display:flex;align-items:center;justify-content:space-between}
.title {font-size:16px;font-weight:650}
.muted {font-size:13px;color:#687085;text-align:center}
.shortcuts {display:grid;grid-template-columns:repeat(5,1fr);margin:20px -9px 3px}
.shortcut {font-size:12px;display:flex;flex-direction:column;align-items:center;gap:7px}
.symbol {position:relative}
.badge {position:absolute;top:-6px;right:-9px;border-radius:12px;background:white;color:#6745d9;border:1px solid #b9a6fa;line-height:15px;font-size:10px;min-width:17px;text-align:center}
.recent {margin:24px 5px 11px}
</style>
