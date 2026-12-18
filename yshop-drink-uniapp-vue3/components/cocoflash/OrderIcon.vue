<template>
  <view class="symbol" :style="{ width: size + 'px', height: size + 'px', backgroundImage: artwork }" />
</template>
<script setup>
import { computed } from 'vue'
const props = defineProps({
  name: { type: String, required: true },
  color: { type: String, default: '#6745d9' },
  size: { type: Number, default: 20 }
})
const paths = {
  bolt:'M14 2 4 14h7l-1 8 10-12h-7z',
  left:'M15 5l-7 7 7 7', right:'M9 6l6 6-6 6', down:'M6 9l6 6 6-6',
  search:'M18 10.5a7.5 7.5 0 1 1-15 0 7.5 7.5 0 1 1 15 0ZM16 16l5 5',
  layers:'M12 3 2 8l10 5 10-5zM2 12l10 5 10-5M2 16l10 5 10-5',
  mine:'M16 7a4 4 0 1 1-8 0 4 4 0 1 1 8 0ZM4 21v-2a6 6 0 0 1 6-6h4a6 6 0 0 1 6 6v2',
  orders:'M5 3h14v18l-3.5-2-3.5 2-3.5-2L5 21zM9 8h6m-6 5h4',
  wallet:'M20 9V7H5a2 2 0 0 1 0-4h12v4M3 5v13a2 2 0 0 0 2 2h15v-4m1-6h-5a3 3 0 0 0 0 6h5zm-4 3h-.5',
  parcel:'M3 7l9-5 9 5v10l-9 5-9-5zM3 7l9 5 9-5m-9 5v10M7.5 4.5l9 5V13',
  truck:'M5 18H2V5h13v13H9m6-10h4l3 5v5h-2M7 16a2.5 2.5 0 1 0 0 5 2.5 2.5 0 1 0 0-5Zm11 0a2.5 2.5 0 1 0 0 5 2.5 2.5 0 1 0 0-5ZM15 13h7',
  review:'M21 13a6 6 0 0 1-6 6h-4l-5 3v-4a6 6 0 0 1-3-5V9a6 6 0 0 1 6-6h6a6 6 0 0 1 6 6zM8 11q4 6 8 0',
  refund:'M3 10a9 9 0 1 1 1 7M3 4v6h6m1-2 3 4 3-4m-6 5h6m-3 0v4',
  clock:'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0ZM12 7v5l3.5 2',
  ok:'M5 12l5 5 9-10', close:'M6 6l12 12M6 18 18 6',
  pin:'M20 10q0 5-8 12Q4 15 4 10a8 8 0 1 1 16 0Zm-5 0a3 3 0 1 1-6 0 3 3 0 1 1 6 0Z'
};

const avatar = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 60 60">
  <circle cx="30" cy="30" r="29" fill="white"/><circle cx="30" cy="30" r="26" fill="#b9adff"/>
      <path d="M11 46Q10 27 20 23C15-2 29 8 29 22H33C40 2 50 13 41 25Q52 34 46 50Q28 65 11 46" fill="#fff8ed"/>
      <path d="M23 34v2m12-2v2m-9 4q3 4 6 0" fill="none" stroke="#443760" stroke-width="2" stroke-linecap="round"/>
    </svg>`
const artwork = computed(() => {
  const svg = props.name === 'avatar' ? avatar :
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="${props.color}" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="${paths[props.name]}"/></svg>`
  return 'url("data:image/svg+xml,' + encodeURIComponent(svg) + '")'
})
</script>
<style scoped>
.symbol { flex: none; background-size: contain; background-repeat: no-repeat; }
</style>
