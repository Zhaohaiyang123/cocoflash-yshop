import assert from 'node:assert/strict'
import { money, fen } from '../../yshop-drink-vue3/src/views/mall/order/cocoflash/afterSales/format.mjs'
assert.equal(money(1798), '¥17.98')
assert.equal(money(-1), '待核实')
assert.equal(fen('17.98'), 1798)
assert.equal(fen('1.001'), null)
console.log('staff amount format checks passed')
