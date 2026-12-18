const assert = require('node:assert/strict')
const fs = require('node:fs')
const { createRequire } = require('node:module')
const path = require('node:path')
const adminRequire = createRequire(path.resolve('yshop-drink-vue3/package.json'))
let ts
try { ts = adminRequire('typescript') } catch (error) {
  if (error.code !== 'MODULE_NOT_FOUND') throw error
  ts = require('typescript')
}
const src = fs.readFileSync('yshop-drink-vue3/src/views/mall/product/storeProduct/DisplayGroupEditor.vue', 'utf8')
const body = src.slice(src.indexOf('function original('), src.indexOf('async function reload('))
function run(code) {
  const js = ts.transpile(code, { target: ts.ScriptTarget.ES2020 })
  return new Function(js + ';return original')()({ color: '棕色', power: '0', custom: 'A' })
}
assert.equal(run(body), '颜色: 棕色 / 光度: 0 / custom: A')
const defect = body.replace(/const labels[\s\S]*?\n  }/, 'const removed = {}')
assert.notEqual(defect, body)
assert.throws(() => run(defect), ReferenceError)
console.log('PASS original labels and missing-map control')
