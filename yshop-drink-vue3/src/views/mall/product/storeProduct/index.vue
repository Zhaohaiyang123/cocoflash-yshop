<template>
  <CocoCatalog v-if="cocoEnabled" />
  <Legacy v-else />
</template>

<script setup lang="ts" name="StoreProduct">
import Legacy from './Legacy.vue'
import CocoCatalog from './CocoCatalog.vue'

const cocoEnabled = import.meta.env.VITE_COCOFLASH_CATALOG === 'true'
</script>
