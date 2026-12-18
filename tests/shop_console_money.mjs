import assert from 'node:assert/strict'
import { parseMoney } from '../yshop-drink-vue3/src/utils/cocoMoney.mjs'
for (const [text, fen] of [['', null], ['0.01', 1], ['0.29', 29], ['72.34', 7234], ['21474836.47', 2147483647]]) assert.equal(parseMoney(text), fen, text)
for (const text of ['0', '-1', '1.001', '21474836.48', '999999999999999999999']) assert.throws(() => parseMoney(text), undefined, text)
console.log('shop console money controls passed')
