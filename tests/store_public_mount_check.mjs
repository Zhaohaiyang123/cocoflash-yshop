import assert from 'node:assert/strict'
import fs from 'node:fs'
import vm from 'node:vm'

const permissionSource = fs.readFileSync('yshop-drink-vue3/src/utils/permission.ts', 'utf8')
const start = permissionSource.indexOf('export function checkPermi(')
const end = permissionSource.indexOf('\n}', start) + 2
assert(start >= 0 && end > start, 'existing permission function unavailable')
const fn = permissionSource.slice(start, end).replace('export function', 'function').replace('value: string[]', 'value')
let permissions = []
const context = {
  useCache: () => ({ wsCache: { get: () => ({ permissions }) } }),
  CACHE_KEY: { USER: 'user' }, t: () => '', console
}
vm.createContext(context)
vm.runInContext(fn, context)
function mounted(enabled) {
  context.enabled = enabled
  return vm.runInContext("enabled && checkPermi(['store:shop:update'])", context)
}
permissions = ['store:shop:update']
assert.equal(mounted(true), true, 'authorized operator must see the editor')
assert.equal(mounted(false), false, 'disabled feature must not mount the editor')
permissions = ['store:shop:query']
assert.equal(mounted(true), false, 'read-only staff must not mount the editor')
permissions = ['*:*:*']
assert.equal(mounted(true), true, 'administrator must see the editor')
const source = fs.readFileSync(process.argv[2] || 'yshop-drink-vue3/src/views/mall/store/shop/index.vue', 'utf8')
assert(source.includes("v-if=\"cocoEnabled && checkPermi(['store:shop:update'])\""),
  'the existing shop page must gate the component before it makes requests')
console.log('Store publication mount guard passed four permission/feature controls')
