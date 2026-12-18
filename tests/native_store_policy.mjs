import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { localApiOrigin, isLocalApi } from '../yshop-drink-uniapp-vue3/components/cocoflash/catalog-logic.mjs'
const root=new URL('../yshop-drink-uniapp-vue3/',import.meta.url)
const approved='https://store.example.test/app-api'
assert.equal(localApiOrigin(approved), '')
assert.equal(localApiOrigin(approved,approved), 'https://store.example.test')
assert.equal(localApiOrigin('https://other.example.test/app-api',approved), '')
assert.equal(localApiOrigin('https://user@store.example.test/app-api','https://user@store.example.test/app-api'), '')
assert.equal(isLocalApi(approved),false)
assert.equal(isLocalApi('http://127.0.0.1:48582/app-api'),true)
const api=await readFile(new URL('pages-cocoflash/buyer-api.js',root),'utf8')
assert.match(api,/if \(!isLocalApi\(catalogApiBase\)\) throw new Error/)
assert.match(api,/weixin-mini-app-login/)
for(const path of ['components/cocoflash/Catalog.vue','pages-cocoflash/account.vue','components/cocoflash/CartBody.vue','pages-user/address/address.vue','pages-user/address/add.vue']) {
 const source=await readFile(new URL(path,root),'utf8')
 assert.match(source,/calc\(var\(--status-bar-height\) \+ (?:80|90)rpx\)/,`${path}: content must start below capsule`)
}
for(const path of ['pages/menu/menu.vue','pages/order/order.vue','pages/mine/mine.vue','pages-user/address/address.vue','pages-user/address/add.vue']) {
 const source=await readFile(new URL(path,root),'utf8')
 assert.doesNotMatch(source,/chooseLocation|getLocation|点餐|外卖|取餐/)
}
const manifest=await readFile(new URL('manifest.json',root),'utf8')
const mp=manifest.slice(manifest.indexOf('"mp-weixin"'),manifest.indexOf('"mp-alipay"'))
assert.doesNotMatch(mp,/getLocation|chooseLocation|scope\.userLocation/)
console.log('PASS: explicit HTTPS allowlist, local-login boundary, capsule padding, and store-only sources')
