import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { supplierState, stateLabel, merchantState, refundState } from '../yshop-drink-vue3/src/views/mall/order/cocoflash/desk/display.mjs'
import { orderStateWithShipment } from '../yshop-drink-vue3/src/views/mall/order/cocoflash/desk/shipment.mjs'

const cases = {
  LOCK_PENDING: '正在确认库存', LOCK_UNKNOWN: '库存情况待核实', SHORTAGE: '库存不足',
  RELEASE_PENDING: '正在释放库存', CANCEL_REQUESTED: '已申请取消，待确认',
  CANCEL_PENDING_PAYMENT_CHECK: '取消待确认，正在核对付款', PAYMENT_CHECK_PENDING: '付款情况待核实',
  PAYMENT_REVIEW: '付款资料待核实', REVIEW_ALLOWED: '资格已核实，待交仓',
  WAIT_PAY: '待付款', QUALIFICATION_HOLD: '待核实资格', PAID_PENDING_HANDOFF: '已付款，待交仓',
  PAID_WAIT_WAREHOUSE: '已付款，等待仓库', REFUND_PENDING: '退款待核实', REFUNDED: '已退款',
  CANCELLED: '已取消', HISTORIC_REVIEW: '历史原单待核实'
}
for (const [code, expected] of Object.entries(cases)) {
  for (let i = 0; i < 2; i++) {
    assert.equal(stateLabel(code), expected, `order ${code}, render ${i}`)
    assert.equal(orderStateWithShipment(code, null, stateLabel), expected, `list ${code}, render ${i}`)
  }
}
const suppliers = { LOCKED:'已锁货', HELD:'已锁货', PARTIAL:'部分锁货，待核实', RELEASED:'已释放库存', SHORTAGE:'库存不足', REVIEWED:'已审核，待交仓', SUBMITTED:'已提交交仓，待仓库确认', WAREHOUSE_CONFIRMED:'仓库已接收，发货待核实' }
const merchants = { SUCCESS:'收款已确认', CLOSED:'交易已关闭', UNPAID:'尚未付款' }
const refunds = { SUCCESS:'退款已确认', PENDING:'退款处理中', PROCESSING:'退款处理中', CLOSED:'退款已关闭', FAILED:'退款失败，待处理' }
for (const [fn, labels] of [[supplierState, suppliers], [merchantState, merchants], [refundState, refunds]])
  for (const [code, expected] of Object.entries(labels)) assert.equal(fn(code), expected, `${code} label`)
for (const input of ['FUTURE_STATE', 'constructor', '__proto__', null, undefined, 1, ['LOCK_PENDING'], { toString: () => 'SUCCESS' }]) {
  for (const [fn, fallback] of [[stateLabel, '状态待核实'], [supplierState, '状态待核实'], [merchantState, '收款状态待核实'], [refundState, '退款状态待核实']])
    assert.equal(fn(input), fallback, `unknown ${String(input)}`)
}

// The selected item, not its audit or a list row, supplies the drawer state.
const template = readFileSync(new URL('../yshop-drink-vue3/src/views/mall/order/cocoflash/desk/index.vue', import.meta.url), 'utf8')
const expectedDetail = '<el-descriptions-item label="商城单号">{{ item.orderNo }}</el-descriptions-item><el-descriptions-item label="订单状态">{{ orderStateWithShipment(item.state, item.shipment, stateLabel) }}</el-descriptions-item>'
assert.ok(template.includes(expectedDetail), 'drawer current state must follow selected order number and use selected item and shipment')
const detail = item => orderStateWithShipment(item.state, item.shipment, stateLabel)
const first = {state:'LOCK_PENDING', shipment:null, audit:[]}
const second = {state:'CANCEL_REQUESTED', shipment:null, audit:[{beforeState:'LOCK_PENDING'}]}
assert.equal(detail(first), '正在确认库存', 'empty history')
assert.equal(detail(second), '已申请取消，待确认', 'selected order must override prior history')
assert.equal(detail(first), '正在确认库存', 'reselected order')
const shipped = {state:'PAID_WAIT_WAREHOUSE', shipment:{orderedBoxes:1, shippedBoxes:1, outstandingBoxes:0, packages:[{parcelId:'P',trackingNo:'T',dispatchedAt:1,lines:[{boxes:1}]}]}}
assert.equal(detail(shipped), '已付款 · 已有发货记录', 'selected parcel evidence')
assert.equal(detail({state:'FUTURE',shipment:null}), '状态待核实', 'unknown detail')
console.log('staff order state controls passed')
