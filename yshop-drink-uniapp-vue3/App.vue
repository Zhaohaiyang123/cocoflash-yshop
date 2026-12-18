<script setup>
import { onLaunch, onShow } from '@dcloudio/uni-app'
import { catalogApiBase } from '@/components/cocoflash/mode'
import { catalogRouteAllowed, localRequestAllowed } from '@/components/cocoflash/catalog-logic.mjs'
onLaunch(() => {
  for (const method of ['request', 'downloadFile', 'uploadFile', 'connectSocket']) {
    uni.addInterceptor(method, { invoke(options) { if (!localRequestAllowed(catalogApiBase, options.url)) return false } })
  }
  for (const method of ['navigateTo', 'redirectTo', 'reLaunch', 'switchTab']) {
    uni.addInterceptor(method, { invoke(options) {
      // #ifdef H5
      // The H5 tab bar maps the first page to the root URL.
      if (method === 'switchTab' && options.url === '/') return
      // #endif
      if (!catalogRouteAllowed(options.url)) {
        uni.showToast({ title: '此功能暂未开放', icon: 'none' })
        return false
      }
    } })
  }
})
onShow(() => {})
</script>
<style>
page { background: #f7f7fc; color: #292b50; font-family: -apple-system, BlinkMacSystemFont, sans-serif; }
button::after { border: 0; }
</style>
