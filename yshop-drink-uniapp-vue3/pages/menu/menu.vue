<template><Catalog ref="catalog" :api-base="catalogApiBase" /></template>
<script setup>
import { ref } from 'vue'
import { onReady, onShow, onHide, onBackPress } from '@dcloudio/uni-app'
import Catalog from '@/components/cocoflash/Catalog.vue'
import { catalogApiBase } from '@/components/cocoflash/mode'
const catalog = ref(null)
let ready = false
onReady(() => {
  ready = true
  catalog.value.refreshOnShow()
})
onShow(() => {
  if (ready) catalog.value.refreshOnShow()
})
onBackPress(() => { if (catalog.value?.isCartOpen()) { catalog.value.closeCart(); return true } return false })
onHide(() => catalog.value?.closeStore())
</script>
