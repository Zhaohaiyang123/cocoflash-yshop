import assert from 'node:assert/strict'
import { supplierState, stateLabel, merchantState, refundState, shipping, safeReason, denied } from '../yshop-drink-vue3/src/views/mall/order/cocoflash/desk/display.mjs'
import { hideCocoShortcuts } from '../yshop-drink-vue3/src/utils/cocoMenus.mjs'
assert.match(supplierState('WAREHOUSE_CONFIRMED'), /仓库已接收/)
assert.doesNotMatch(supplierState('WAREHOUSE_CONFIRMED'), /已发货/)
assert.match(supplierState('SUBMITTED'), /待仓库确认/)
assert.equal(supplierState('NEW_CODE'), '状态待核实')
assert.equal(stateLabel('PAID_WAIT_WAREHOUSE'), '已付款，等待仓库')
assert.equal(merchantState('UNPAID'), '尚未付款')
assert.equal(merchantState('UNKNOWN'), '收款状态待核实')
assert.equal(refundState('SUCCESS'), '退款已确认')
assert.match(shipping({shippedBoxes:2, orderedBoxes:2, packages:[]}), /待核实/)
assert.match(shipping({shippedBoxes:2, orderedBoxes:2, outstandingBoxes:0, packages:[{parcelId:'P',trackingNo:'A',dispatchedAt:123,lines:[{boxes:2,lot:'L'}]}]}), /已发 2/)
assert.match(shipping({shippedBoxes:2, incompleteReason:'MISSING_LOT', packages:[{dispatchedAt:123}]}), /待核实/)
assert.doesNotMatch(safeReason('MISSING_LOT'), /MISSING_LOT/)
assert.equal(denied({code:403}), true)
assert.equal(denied(new Error('network')), false)
const routes=[{path:'/',children:[{path:'index'}]},{path:'/mall',children:[{path:'product'},{path:'desk'},{path:'qualification'}]}]
const filtered=hideCocoShortcuts(routes,['/mall/product','/mall/desk'])
assert.deepEqual(filtered.map(r=>r.path), ['/mall'])
assert.deepEqual(filtered[0].children.map(r=>r.path), ['qualification'])
console.log('staff display and navigation controls passed')
