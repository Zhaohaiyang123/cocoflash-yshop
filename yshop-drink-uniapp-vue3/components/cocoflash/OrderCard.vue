<template>
  <view class="order-card" role="button" @tap="emit('open')">
    <view class="row head">
      <view class="stamp"><text class="date">{{ info.date }}</text><text class="number">订单号 {{ entry.order.orderNo }}</text></view>
      <text class="status" :class="info.statusTone || (entry.category === 'CLOSED' ? 'closed' : '')">{{ entry.statusText }}</text>
    </view>
    <OrderItem v-for="line in entry.order.lines" :key="line.lineId" :line="line" />
    <view v-if="!info.boxes" class="missing">商品明细待核实</view>
    <view class="total">
      <text v-if="info.boxes" class="count">共 {{ info.boxes }} 盒</text>
      <text>{{ info.label }} <text class="price">{{ money(info.amount) }}</text></text>
    </view>
    <view class="row action">
      <view class="hint" :class="info.hintTone"><OrderIcon v-if="info.canPay" name="clock" :size="15" color="#687085" />{{ info.hint }}</view>
      <text class="pill" :class="{ primary: info.canPay, tinted: entry.canReview || entry.category === 'RECEIVE' }">{{ info.action }}</text>
    </view>
  </view>
</template>
<script setup>
import { computed } from 'vue'
import OrderItem from './OrderItem.vue'
import OrderIcon from './OrderIcon.vue'
import { money } from './catalog-logic.mjs'
import { cardInfo } from './order-center.mjs'
const props = defineProps({ entry: { type: Object, required:true } })
const emit = defineEmits(['open'])
const info = computed(() => cardInfo(props.entry))
</script>
<style scoped>
.order-card {background:white;border-radius:18px;padding:14px 15px;box-shadow:0 2px 6px #242b5310;margin-bottom:11px;font-size:12px;color:#20253e;font-variant-numeric:tabular-nums}
.row {display:flex;align-items:center;justify-content:space-between;gap:10px}
.head {line-height:18px;align-items:flex-start}
.stamp {min-width:0;display:flex;flex-wrap:wrap;align-items:center;gap:2px 8px}
.date,.status {font-weight:600;font-size:13px}
.status {max-width:45%;flex:none;color:#6745d9;text-align:right}
.unpaid {color:#bf511d}
.number,.count,.closed,.neutral,.unverified,.action,.missing {color:#687085}
.positive {color:#147764}
.number {word-break:break-all}
.missing {margin-top:14px}
.total {display:flex;align-items:baseline;justify-content:flex-end;gap:10px;margin-top:13px}
.price {font-size:19px;font-weight:700;line-height:1.1}
.action {margin-top:12px;padding-top:12px;border-top:1px solid #eeeff5}
.hint {display:flex;align-items:center;gap:5px;word-break:break-all}
.pill {line-height:32px;border-radius:40px;border:1px solid #dfe1ec;padding:0 17px;font-size:13px;color:#20253e;flex:none;font-weight:550}
.tinted {background:#f0edff;color:#5937c8;border-color:transparent}
.primary {background:#6745d9;color:white;border-color:#6745d9}
</style>
