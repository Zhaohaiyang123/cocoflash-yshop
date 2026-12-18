<template>
  <view class="item">
    <view class="art" aria-hidden="true">
      <view class="box"><text>CocoFlash</text><view class="wave" /></view>
      <view class="lens" />
    </view>
    <view class="info">
      <view class="title">{{ line.displayName || '商品名称待核实' }}</view>
      <view class="spec">{{ specification(line.values) || '规格待核实' }}</view>
      <view class="unit"><text>{{ money(line.unitFen) }}</text><text class="qty">× {{ line.boxes }}</text></view>
    </view>
  </view>
</template>
<script setup>
import { specification } from '@/pages-cocoflash/after-sale-logic.mjs'
import { money } from './catalog-logic.mjs'
defineProps({ line: { type: Object, required: true } })
</script>
<style scoped>
.item {display:flex;align-items:center;gap:12px;margin-top:14px}
.art {position:relative;flex:none;width:82px;height:82px;overflow:hidden;border-radius:13px;background:linear-gradient(140deg,#f6f2ff,#d1c6f7)}
.box {position:absolute;left:11px;top:14px;width:39px;height:53px;overflow:hidden;border-radius:2px;transform:rotate(-9deg);background:linear-gradient(155deg,white,#f3edff 45%,#b29ae8);box-shadow:6px -2px 0 #8973bd,4px 6px 10px #53408455;color:#66529b;text-align:center;font:8px/20px Georgia,serif}
.wave {width:52px;height:45px;border-radius:50%;border:1px solid white;background:linear-gradient(#b29ae8,transparent);box-shadow:0 -4px 0 #d0c2ff,0 -5px 0 white}
.lens {position:absolute;bottom:11px;right:8px;width:32px;height:32px;border-radius:50%;border:1px solid white;box-shadow:0 4px 7px #44317055;background:radial-gradient(circle at 68% 23%,white 0 5%,transparent 8%),radial-gradient(circle,#faf9ff 30%,#b9a9d2 42%,#84709e 70%,#f8f6ff 71%);box-sizing:border-box}
.info {flex:1;min-width:0;word-break:break-all}
.title {font-size:15px;font-weight:600;line-height:1.4}
.spec {font-size:12px;color:#687085;margin:4px 0}
.unit {display:flex;align-items:center;justify-content:space-between;font-size:14px;font-weight:600}
.qty {font-size:13px;font-weight:400;color:#687085}
</style>
