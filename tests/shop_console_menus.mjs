import assert from 'node:assert/strict'
import { filterCocoMenus, hasCatalog, firstCocoPath } from '../yshop-drink-vue3/src/utils/cocoMenus.mjs'
const menus = [{ path: '/mall', visible: true, children: [
  { path: 'food', visible: true, component: 'mall/shop/food/index' },
  { path: 'product', visible: true, component: 'mall/product/storeProduct/index' },
  { path: 'desk', visible: true, component: 'mall/order/cocoflash/desk/index' }
]}]
const filtered = filterCocoMenus(menus)
assert.deepEqual(filtered[0].children.map(x => x.path), ['product', 'desk'], 'only allowed server-returned pages should survive')
assert.equal(hasCatalog(filtered), true)
assert.equal(firstCocoPath(filtered), '/mall/product')
const restricted = filterCocoMenus([{ ...menus[0], children: [menus[0].children[2]] }])
assert.equal(hasCatalog(restricted), false, 'restricted employee must not receive product page')
assert.equal(firstCocoPath(restricted), '/mall/desk')
assert.deepEqual(filterCocoMenus([{ path: '/food', component: 'mall/shop/food/index' }]), [], 'legacy page must not be registered')
assert.equal(firstCocoPath([]), null)
console.log('shop console menu controls passed')
const shopMenu = [{ path: '/mall/store/shop', visible: true, component: '/mall/store/shop/index' }]
assert.equal(filterCocoMenus(shopMenu, ['store:shop:query']).length, 0, 'store settings requires update permission')
const shop = filterCocoMenus(shopMenu, ['store:shop:update'])
assert.equal(shop.length, 1, 'server leading slash must retain store settings')
const { findCocoPath } = await import('../yshop-drink-vue3/src/utils/cocoMenus.mjs')
assert.equal(findCocoPath(filtered, 'mall/order/cocoflash/desk/index'), '/mall/desk')
assert.equal(findCocoPath(restricted, 'mall/product/storeProduct/index'), null, 'shortcuts must not grant a missing page')
