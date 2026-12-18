<template>
  <CocoCatalog v-if="catalogAvailable" />
  <ContentWrap v-else>
    <h2>商城运营工作台</h2>
    <p>请从左侧菜单选择您有权限的工作。</p>
  </ContentWrap>
</template>
<script setup lang="ts">
import CocoCatalog from '@/views/mall/product/storeProduct/CocoCatalog.vue'
import { CACHE_KEY, useCache } from '@/hooks/web/useCache'
import { hasCatalog, filterCocoMenus, firstCocoPath } from '@/utils/cocoMenus.mjs'
import { onMounted } from 'vue'
import { useRouter } from 'vue-router'
const menus = useCache().wsCache.get(CACHE_KEY.ROLE_ROUTERS) || []
const catalogAvailable = hasCatalog(menus)
const router = useRouter()
onMounted(() => {
  if (!catalogAvailable) {
    const path = firstCocoPath(filterCocoMenus(menus, useCache().wsCache.get(CACHE_KEY.USER)?.permissions || []))
    if (path) router.replace(path)
  }
})
</script>
