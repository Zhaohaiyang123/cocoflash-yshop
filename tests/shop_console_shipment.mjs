import assert from 'node:assert/strict'
import { shipmentEvidence, shipmentText, orderStateWithShipment, createShipmentRefresh, keepShipmentEvidence } from '../yshop-drink-vue3/src/views/mall/order/cocoflash/desk/shipment.mjs'
const parcel = (trackingNo, boxes, lot = null) => ({ trackingNo, parcelId: trackingNo, dispatchedAt: 123, lines: [{ boxes, lot }] })
const full = { orderNo: 'ORDER-A', orderedBoxes: 3, shippedBoxes: 3, outstandingBoxes: 0, packages: [parcel('WAY-1', 1), parcel('WAY-2', 2)], incompleteReason: null }
const e = shipmentEvidence(full)
assert.equal(e.consistent, true, 'two dispatched parcels and all three boxes must agree')
assert.deepEqual(e.confirmed.map(p => p.trackingNo), ['WAY-1', 'WAY-2'], 'both waybills must survive')
assert.equal(e.missingLot, true, 'missing lot is separate from dispatch')
assert.match(shipmentText(full), /已发 3 \/ 3 盒，待发 0 盒/)
assert.match(shipmentText({ ...full, orderedBoxes: 4, outstandingBoxes: 1 }), /待发 1 盒/, 'partial delivery must not imply all sent')
assert.match(shipmentText({ ...full, incompleteReason: '最近一次物流读取待核实: INCOMPLETE' }), /已发 3/, 'later incomplete read retains established count')
assert.match(shipmentText({ ...full, shippedBoxes: 2, outstandingBoxes: 1 }), /数量待核实/, 'box sum must agree even when totals add up')
assert.match(shipmentText({ ...full, shippedBoxes: null }), /数量待核实/, 'missing counts must not claim completion')
assert.equal(shipmentEvidence({ ...full, packages: [parcel('WAY-1', 1), { ...parcel('WAY-2', 2), dispatchedAt: null }] }).confirmed.length, 1, 'label without dispatch time cannot be confirmed')
assert.equal(shipmentEvidence({ ...full, packages: [parcel('WAY-1', 1), parcel('WAY-1', 2)] }).confirmed.length, 0, 'duplicate waybill cannot establish a parcel')
assert.equal(orderStateWithShipment('PAID_WAIT_WAREHOUSE', full, () => '等待仓库'), '已付款 · 已有发货记录')
assert.match(orderStateWithShipment('PAID_WAIT_WAREHOUSE', { ...full, shippedBoxes: 2 }, () => '等待仓库'), /已有发货记录，数量待核实/)
let current = 'ORDER-A', view = full, state = '', resolveFetch
const refresh = createShipmentRefresh({ current: () => current, fetchResult: () => new Promise(resolve => { resolveFetch = resolve }), apply: x => { view = x }, status: x => { state = x } })
let pending = refresh.refresh('ORDER-A'); current = 'ORDER-B'; refresh.invalidate(); view = { orderNo: 'ORDER-B' }; resolveFetch(full); await pending
assert.equal(view.orderNo, 'ORDER-B', 'late response must not overwrite a different order')
current = 'ORDER-A'; view = full
const fail = createShipmentRefresh({ current: () => current, fetchResult: async () => { throw new Error('failed') }, apply: x => { view = x }, status: x => { state = x } })
await fail.refresh('ORDER-A')
assert.equal(state, 'error', 'failed read must be visible')
assert.equal(view, full, 'failed read must retain previous evidence')
const mismatch = createShipmentRefresh({ current: () => current, fetchResult: async () => ({ ...full, orderNo: 'OTHER' }), apply: x => { view = x }, status: x => { state = x } })
await mismatch.refresh('ORDER-A')
assert.equal(state, 'error', 'wrong original must be rejected')
assert.equal(view, full)
console.log('shipment display and refresh controls passed')

const retained = keepShipmentEvidence(full, { ...full, shippedBoxes: 1, outstandingBoxes: 2, packages: [parcel('WAY-1', 1)], incompleteReason: '最近一次读取不完整' })
assert.deepEqual(retained.packages.map(p => p.trackingNo), ['WAY-1', 'WAY-2'], 'partial refresh must retain prior waybills')
assert.ok(retained.incompleteReason, 'retained evidence must identify incomplete latest read')

const dated = { ...full, packages: [ { ...parcel('WAY-1', 1, 'LOT-1'), pickedUpAt: 200 }, parcel('WAY-2', 2) ] }
const omittedLot = keepShipmentEvidence(dated, { ...full, incompleteReason: 'incomplete' })
assert.equal(omittedLot.packages[0].lines[0].lot, 'LOT-1', 'incomplete refresh must preserve earlier lot')
assert.equal(omittedLot.packages[0].pickedUpAt, 200, 'incomplete refresh must preserve earlier milestones')
