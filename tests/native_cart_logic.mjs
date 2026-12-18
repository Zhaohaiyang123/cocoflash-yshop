import assert from 'node:assert/strict'
import { scope, addLine, setBoxes, selectedLines, validQuote, changes, noOrderCreated } from '../yshop-drink-uniapp-vue3/pages-cocoflash/cart-logic.mjs'
const base='http://127.0.0.1:48582/app-api', origin='http://127.0.0.1:48582'
assert.notEqual(scope(base,origin,'token',1),scope(base,origin,'token',2))
assert.notEqual(scope(base,origin,'token',1),scope(base,origin,'',null))
assert.equal(scope('https://example.com/app-api',origin,'token',1),'')
let lines=addLine([],{skuId:10,displayName:'A'},1);lines=addLine(lines,{skuId:10,displayName:'A'},2);lines=addLine(lines,{skuId:11,displayName:'B'},3)
assert.equal(lines[0].boxes,3);assert.equal(lines.length,2)
assert.throws(()=>setBoxes(lines,10,0),/整数/);assert.throws(()=>setBoxes(lines,10,1.5),/整数/)
lines=setBoxes(lines,11,4);lines[1].selected=false;assert.deepEqual(selectedLines(lines),[{skuId:10,boxes:3}])
assert.equal(validQuote({quoteId:'q',snapshot:{lines:[],canSubmit:true}}),true);assert.equal(validQuote({quoteId:'q'}),false)
let before={role:'WHOLESALE',freightFen:800,totalFen:30000,lines:[{skuId:10,unitFen:2000,boxes:1}]};let after={...before,totalFen:31000,lines:[{skuId:10,displayName:'A',unitFen:3000,boxes:1}]}
assert.ok(changes(before,after).some(x=>x.includes('¥20.00')&&x.includes('¥30.00')))
assert.equal(noOrderCreated({code:'QUOTE_CHANGED_BEFORE_ORDER',orderCreated:false}),true)
assert.equal(noOrderCreated({code:'QUOTE_CHANGED_BEFORE_ORDER'}),false)
assert.equal(noOrderCreated({code:'OTHER',orderCreated:false}),false)
assert.equal(noOrderCreated({code:'QUOTE_CHANGED_BEFORE_ORDER',orderCreated:true}),false)
console.log('PASS: account/origin isolation, combined SKU, quantities, selection, quote shape and price change and definitive no-order result (7 groups)')
