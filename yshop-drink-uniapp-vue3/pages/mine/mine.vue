<template><Account ref="account" /></template>
<script setup>
import { ref, nextTick } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import Account from '@/pages-cocoflash/account.vue'
const account = ref(null)
onShow(() => nextTick(() => account.value?.refresh()))
</script>
