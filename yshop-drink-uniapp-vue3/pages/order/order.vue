<template><OrderList ref="orders" /></template>
<script setup>
import { ref, nextTick } from 'vue'
import { onShow, onPullDownRefresh } from '@dcloudio/uni-app'
import OrderList from '@/components/cocoflash/OrderList.vue'
const orders = ref(null)
onShow(() => nextTick(() => orders.value?.load()))
onPullDownRefresh(async () => { await orders.value?.load(); uni.stopPullDownRefresh() })
</script>
