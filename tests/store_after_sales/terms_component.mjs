import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { runInNewContext } from 'node:vm'

const require = createRequire(new URL('../../yshop-drink-vue3/package.json', import.meta.url))
const ts = require('typescript'), { parse, compileTemplate } = require('vue/compiler-sfc')
const vue = readFileSync(new URL('../../yshop-drink-vue3/src/views/mall/order/cocoflash/rule/index.vue', import.meta.url), 'utf8')
const parsed = parse(vue)
assert.deepEqual(parsed.errors, [])
assert.deepEqual(compileTemplate({ source: parsed.descriptor.template.content, filename: 'index.vue', id: 'terms' }).errors, [])
const source = parsed.descriptor.scriptSetup.content + '\nexports.ui = { load, edit, save, days, rule, visible, history, editError, error }'
const code = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 } }).outputText
const initial = { version: 1, wholesaleMinimum: 12, freightFen: 900, procurementReturnDays: 7 }
const changed = { ...initial, version: 2, procurementReturnDays: 14 }
let current = initial, writes = [], confirmation, readsFail = false, cancel = false, conflict = false
const request = {
  get: async ({ url }) => {
    if (readsFail) throw Error('offline')
    return url.endsWith('/history') ? [current] : current
  },
  put: async ({ data }) => {
    writes.push(data)
    if (conflict) throw Error('stale')
    return current = { ...data, version: data.version + 1 }
  }
}
const context = { exports: {}, ref: value => ({ value }), onMounted() {}, require: name => {
  if (name === '@/config/axios') return { default: request }
  if (name === 'element-plus') return { ElMessageBox: { confirm: async text => {
    confirmation = text
    if (cancel) throw Error('cancel')
  } } }
  throw Error(name)
} }
runInNewContext(code, context)
const ui = context.exports.ui
await ui.load()
ui.edit()
ui.days.value = '21'
current = changed
await ui.load()
await ui.save()
assert.equal(writes.length, 0, 'old draft cannot borrow the refreshed version')
assert.match(ui.editError.value, /变更/)
assert.equal(ui.rule.value.procurementReturnDays, 14)
ui.visible.value = false
ui.edit()
for (const days of ['0', '-1', '1.5', '2147483648', '']) {
  ui.days.value = days
  await ui.save()
  assert.match(ui.editError.value, /正整数/)
}
ui.days.value = '21'
cancel = true
await ui.save()
assert.match(confirmation, /14 天 → 21 天/)
assert.equal(writes.length, 0)
cancel = false
conflict = true
await ui.save()
assert.equal(ui.editError.value, 'stale')
assert.equal(ui.rule.value.version, 2)
assert.equal(ui.visible.value, true)
conflict = false
readsFail = true
await Promise.all([ui.save(), ui.save()])
assert.equal(writes.length, 2, 'one failed write and one successful write')
assert.equal(writes.at(-1).version, 2)
assert.equal(ui.rule.value.procurementReturnDays, 21)
assert.equal(ui.history.value[0].version, 3)
assert.equal(ui.error.value, 'offline')
readsFail = false
current = initial
await ui.load()
assert.equal(ui.rule.value.version, 3, 'stale read after save cannot regress the rule')
console.log('Checkout rule component checks passed')

const permission = readFileSync(new URL('../../yshop-drink-vue3/src/permission.ts', import.meta.url), 'utf8')
const guard = permission.match(/if \((import\.meta\.env\.VITE_COCOFLASH_CATALOG[^\n]+)\) next\('\/404'\)/)
assert.ok(guard, 'catalog route guard exists')
const blocked = new Function('to', `return ${guard[1].replace('import.meta.env.VITE_COCOFLASH_CATALOG', "'true'")}`)
const route = { path: '/infra/checkout-rule', name: 'CocoflashCheckoutRule', matched: [{ name: 'CocoflashCheckoutRule' }] }
assert.equal(blocked(route), false, 'registered checkout rule must pass')
assert.equal(blocked({ ...route, path: '/infra/other' }), true, 'other infrastructure paths remain blocked')
assert.equal(blocked({ ...route, matched: [] }), true, 'unmatched checkout rule remains blocked')
assert.equal(blocked({ ...route, name: 'Other' }), true, 'different route name remains blocked')
