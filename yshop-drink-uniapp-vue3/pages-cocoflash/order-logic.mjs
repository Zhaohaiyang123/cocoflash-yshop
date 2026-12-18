export const stateLabels = { LOCK_PENDING:'正在确认库存', LOCK_UNKNOWN:'库存结果待核实', WAIT_PAY:'待付款', SHORTAGE:'库存不足', RELEASE_PENDING:'正在释放库存', CANCEL_REQUESTED:'正在取消', CANCEL_PENDING_PAYMENT_CHECK:'取消待核实付款', CANCELLED:'已取消', PAID:'已付款', PAID_HOLD:'已付款，待核实', REVIEW_ALLOWED:'已付款，待交仓', PAID_PENDING_HANDOFF:'已付款，待交仓', PAID_WAIT_WAREHOUSE:'已付款，仓库已接单', QUALIFICATION_HOLD:'已付款，资格待核实', PAYMENT_CHECK_PENDING:'付款结果待核实', PAYMENT_UNCERTAIN:'付款结果待核实', PAYMENT_REVIEW:'付款结果待核实', REFUND_PENDING:'退款处理中', REFUNDED:'已退款', HISTORIC_REVIEW:'订单待核实' }
export function stateText(value) { return Object.hasOwn(stateLabels, value) ? stateLabels[value] : '订单状态待核实' }
export function orderStateText(order) {
  if (order?.state === 'PAID_WAIT_WAREHOUSE' && (typeof order.handoffNo !== 'string' || !order.handoffNo.trim() || parseServerTime(order.warehouseAcceptedAt) == null)) return '已付款，仓库接单待核实'
  return stateText(order?.state)
}
export function parseServerTime(value) {
  if (typeof value === 'number') return Number.isSafeInteger(value) && value >= 1000000000000 && value <= 253402300799999 ? value : null
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}:\d{2}(?:\.\d{1,3})?(?:Z|[+-]\d{2}:\d{2})?$/.test(value)) return null
  const parts = value.match(/^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2}):(\d{2})/).slice(1).map(Number)
  const [year, month, day, hour, minute, second] = parts
  const calendar = new Date(Date.UTC(year, month - 1, day, hour, minute, second))
  if (year < 2001 || calendar.getUTCFullYear() !== year || calendar.getUTCMonth() !== month - 1 || calendar.getUTCDate() !== day || calendar.getUTCHours() !== hour || calendar.getUTCMinutes() !== minute || calendar.getUTCSeconds() !== second) return null
  const normalized = /(?:Z|[+-]\d\d:\d\d)$/.test(value) ? value.replace(' ', 'T') : value.replace(' ', 'T') + '+08:00'
  const timestamp = Date.parse(normalized)
  return Number.isFinite(timestamp) ? timestamp : null
}
export function formatServerTime(value) {
  const timestamp = parseServerTime(value)
  if (timestamp == null) return '时间待核实'
  const date = new Date(timestamp + 8 * 60 * 60 * 1000), pad = n => String(n).padStart(2, '0')
  return `${date.getUTCFullYear()}-${pad(date.getUTCMonth()+1)}-${pad(date.getUTCDate())} ${pad(date.getUTCHours())}:${pad(date.getUTCMinutes())}:${pad(date.getUTCSeconds())}`
}
export function remainingSeconds(deadline, now) {
  const value = parseServerTime(deadline)
  return value == null ? null : Math.max(0, Math.ceil((value - now) / 1000))
}

export function countdown(seconds) { if (seconds == null) return '截止时间待核实'; return `${Math.floor(seconds/60)} 分 ${String(seconds%60).padStart(2,'0')} 秒` }
export function canStartPayment(order, now) { const seconds=remainingSeconds(order?.paymentDeadline,now); return order?.state === 'WAIT_PAY' && order?.canPay === true && seconds != null && seconds > 0 }
export function canCancel(order) { return ['LOCK_PENDING','LOCK_UNKNOWN','WAIT_PAY'].includes(order?.state) }
export function isOriginalOrderNo(value) { return typeof value === 'string' && (/^[0-9a-f]{32}$/.test(value) || /^[1-9][0-9]{0,18}$/.test(value)) }
export function isOriginalOrder(value) { return value?.orderCreated === true && isOriginalOrderNo(value.orderNo) }
export function matchesRestoreLines(order, lines) {
  if (!Array.isArray(order?.lines) || !Array.isArray(lines) || !lines.length || lines.length !== order.lines.length) return false
  const originals = new Map(order.lines.map(x => [x.lineId, x])); if (originals.size !== order.lines.length) return false
  const seen = new Set()
  for (const item of lines) { const old = originals.get(item.lineId); if (!old || seen.has(item.lineId) || String(old.skuId) !== String(item.skuId) || old.boxes !== item.boxes) return false; seen.add(item.lineId) }
  return true
}

export function validShipment(data, order) {
  if (!data || data.orderNo !== order?.orderNo || !['UNKNOWN','NOT_SHIPPED','PARTIAL','SHIPPED'].includes(data.state) || !Array.isArray(data.packages)) return false
  if (![data.orderedBoxes,data.shippedBoxes,data.outstandingBoxes].every(n=>n === null || (Number.isSafeInteger(n) && n >= 0))) return false
  if (data.state === 'SHIPPED' && data.outstandingBoxes !== 0) return false
  if (data.state === 'PARTIAL' && (!Number.isSafeInteger(data.outstandingBoxes) || data.outstandingBoxes <= 0)) return false
  if (data.orderedBoxes != null && data.shippedBoxes != null && data.outstandingBoxes != null && data.orderedBoxes !== data.shippedBoxes + data.outstandingBoxes) return false
  const originals = new Map((order.lines || []).map(line=>[line.lineId,line])), seen = new Set(), tracking = new Set(), shippedByLine = new Map()
  if(originals.size !== (order.lines || []).length) return false
  const ordered=(order.lines || []).map(line=>line.boxes)
  if(data.orderedBoxes != null && ordered.every(n=>Number.isSafeInteger(n)&&n>0) && ordered.reduce((sum,n)=>sum+n,0)!==data.orderedBoxes)return false
  let total=0
  for(const p of data.packages){
    if(!p.parcelId || seen.has(p.parcelId) || p.dispatchedAt == null || parseServerTime(p.dispatchedAt) == null || !Array.isArray(p.lines) || !p.lines.length) return false
    seen.add(p.parcelId)
    if(p.trackingNo){if(tracking.has(p.trackingNo))return false;tracking.add(p.trackingNo)}
    for(const line of p.lines){
      const original=originals.get(line.lineId)
      if(!original || !Number.isSafeInteger(line.boxes) || line.boxes<=0)return false
      const count=(shippedByLine.get(line.lineId)||0)+line.boxes
      if(!Number.isSafeInteger(count) || (Number.isSafeInteger(original.boxes) && count>original.boxes))return false
      shippedByLine.set(line.lineId,count);total+=line.boxes
      if(!Number.isSafeInteger(total))return false
    }
  }
  if(data.shippedBoxes != null && total !== data.shippedBoxes)return false
  if(data.state==='NOT_SHIPPED' && (data.shippedBoxes!==0 || data.packages.length))return false
  if(data.state==='PARTIAL' && (!Number.isSafeInteger(data.shippedBoxes) || data.shippedBoxes<=0))return false
  if(data.state==='SHIPPED' && (!Number.isSafeInteger(data.orderedBoxes) || data.orderedBoxes<=0 || data.shippedBoxes!==data.orderedBoxes))return false
  return true
}

export function signatureText(parcel, shipment, failed) { if (parcel?.signedAt != null) return formatServerTime(parcel.signedAt); return !failed && shipment && !shipment.incompleteReason && shipment.state !== 'UNKNOWN' && parcel?.pickedUpAt != null ? '尚未签收' : '待核实' }

function realIdentifier(value) { return typeof value === 'string' && !!value.trim() && !['null','undefined','none','-','0'].includes(value.trim().toLowerCase()) }

export function provenShipment(order, shipment) {
  const paid = parseServerTime(order?.paidAt)
  if (!isOriginalOrder(order) || !['PAID','PAID_WAIT_WAREHOUSE','SHIPPED','COMPLETED'].includes(order.state) || (order.state === 'PAID_WAIT_WAREHOUSE' && orderStateText(order) !== '已付款，仓库已接单') || paid == null || !Array.isArray(order.lines) || !order.lines.length || order.lines.some(x => !x.lineId || !Number.isSafeInteger(x.boxes) || x.boxes <= 0) || !shipment || !validShipment(shipment, order)) return false
  if (!['PARTIAL','SHIPPED'].includes(shipment.state) || ![shipment.orderedBoxes,shipment.shippedBoxes,shipment.outstandingBoxes].every(Number.isSafeInteger) || !shipment.packages.length) return false
  const tracking = new Set(), parcels = new Set()
  for (const p of shipment.packages) {
    if (!realIdentifier(p.parcelId) || !realIdentifier(p.trackingNo) || !realIdentifier(p.carrier) || tracking.has(p.trackingNo.trim()) || parcels.has(p.parcelId.trim())) return false
    tracking.add(p.trackingNo.trim()); parcels.add(p.parcelId.trim())
    const dispatched = parseServerTime(p.dispatchedAt), picked = p.pickedUpAt == null ? null : parseServerTime(p.pickedUpAt), signed = p.signedAt == null ? null : parseServerTime(p.signedAt)
    if (dispatched == null || dispatched < paid || (p.pickedUpAt != null && (picked == null || picked < dispatched)) || (p.signedAt != null && (signed == null || picked == null || signed < picked))) return false
  }
  return true
}

export function detailStateText(order, shipment, stale) {
  const fallback = orderStateText(order)
  if (stale || order?.state !== 'PAID_WAIT_WAREHOUSE' || shipment?.incompleteReason || !provenShipment(order, shipment)) return fallback
  return shipment.state === 'PARTIAL' ? '部分发货' : '已发货'
}

export function customerReason(value) { const reason = typeof value === 'string' ? value.trim() : ''; return /[\u3400-\u9fff]/.test(reason) ? reason : '' }
export function shipmentIncompleteText(reason) { if (reason === '物流资料尚未核实，部分批号未提供；已核实包裹仍可查看') return '部分批号待核实，已核实的包裹仍可查看。'; return customerReason(reason) ? customerReason(reason) + '，请重试。' : '物流资料待核实，请重试。' }

export function orderReason(order) { const stale = order?.state === 'PAID_WAIT_WAREHOUSE' && orderStateText(order) === '已付款，仓库已接单' && order.reason === '已付款，等待原单交仓确认'; const success = order?.state === 'PAID_WAIT_WAREHOUSE' && order.reason === '已付款，原单交仓已确认'; const reason = customerReason(order?.reason); return stale || success || reason === orderStateText(order) ? '' : reason }

export function earlierShipment(shipment, refreshing) {
  if (!Array.isArray(shipment?.packages) || !shipment.packages.length) return false
  if (refreshing) return true
  return !!shipment?.incompleteReason && shipment.incompleteReason !== '物流资料尚未核实，部分批号未提供；已核实包裹仍可查看'
}

export function showShipment(order) { return isOriginalOrder(order) && ['PAID','PAID_HOLD','REVIEW_ALLOWED','PAID_PENDING_HANDOFF','PAID_WAIT_WAREHOUSE','QUALIFICATION_HOLD','REFUND_PENDING','REFUNDED','SHIPPED','COMPLETED'].includes(order.state) && parseServerTime(order.paidAt) != null }

export function showPaidDetails(order) { return showShipment(order) }

// /detail may recover a payment or warehouse handoff. The center read follows it.
export function sameCenterOrder(order, entry) {
  const other = entry?.order
  return isOriginalOrder(order) && isOriginalOrder(other) && order.orderNo === other.orderNo &&
    order.state === other.state && order.paidAt === other.paidAt &&
    order.snapshot?.totalFen === other.snapshot?.totalFen &&
    ['PAY','SHIP','RECEIVE','REVIEW','CLOSED','DONE','CHECK'].includes(entry.category)
}

export function paymentReceipt(order, entry) {
  const receipt = entry?.payment
  if (!sameCenterOrder(order, entry) || !showShipment(order) || order.canPay === true ||
      receipt?.channel !== 'LOCAL_SIMULATOR' || !realIdentifier(receipt.transactionId) ||
      !Number.isSafeInteger(receipt.amountFen) || receipt.amountFen <= 0 || receipt.amountFen !== order.snapshot?.totalFen ||
      parseServerTime(receipt.paidAt) !== parseServerTime(order.paidAt)) return null
  return receipt
}

export function paymentDisplayConflict(order, entry) {
  return order?.canPay === true || entry?.order?.canPay === true ||
    (order?.state !== 'REFUNDED' && (order?.cancelRequested === true || entry?.order?.cancelRequested === true))
}

// Color only the fact described by this message, never an entire order.
export function orderMessageTone(order, entry, text) {
  const receipt = !paymentDisplayConflict(order, entry) && paymentReceipt(order, entry)
  const category = entry?.category
  const paid = receipt &&
    ['SHIP','RECEIVE','REVIEW','DONE'].includes(category) &&
    ['PAID','PAID_PENDING_HANDOFF','PAID_WAIT_WAREHOUSE','SHIPPED','COMPLETED'].includes(order.state)
  const refunded = receipt && category === 'CLOSED' && order.state === 'REFUNDED' &&
    entry.order.refundState === 'SUCCESS' && entry.order.inventoryReleaseState === 'RELEASED' &&
    order.refundState === 'SUCCESS' && order.inventoryReleaseState === 'RELEASED'
  const tone = verified => verified ? 'positive' : 'unverified'
  switch (text) {
    case '已付款（模拟）':
      return tone(paid || refunded)
    case '已付款':
    case '已付款，待交仓':
    case '已付款，待安排发货':
    case '已付款，等待原单交仓确认':
      return tone(paid && category === 'SHIP' && ['PAID','PAID_PENDING_HANDOFF'].includes(order.state) &&
        ['已付款','已付款，待交仓','已付款，待安排发货','已付款，等待原单交仓确认'].includes(entry.statusText))
    case '已退款':
      return tone(refunded)
    case '已确认收货':
    case '已评价':
    case '已完成': {
      const confirmed = parseServerTime(entry?.confirmedAt)
      const reviewed = category === 'DONE' && validReview(entry.review?.score, entry.review?.comment ?? '')
      const reviewable = category === 'REVIEW' && entry.canReview === true && !entry.review
      return tone(paid && order.state !== 'PAID_PENDING_HANDOFF' && !entry.canConfirm &&
        confirmed != null && confirmed >= parseServerTime(receipt.paidAt) &&
        (reviewed || (text === '已确认收货' && reviewable)))
    }
    case '待付款':
    case '待发货':
    case '待收货':
    case '待评价':
    case '付款确认中':
    case '正在确认付款':
    case '正在确认付款，请勿重复支付。':
    case '付款结果待核实':
    case '付款凭证待核实':
      return 'neutral'
    default:
      return ''
  }
}

// Compare every dispatch field, independent of the order in which parcels and lines were read.
function parcelFacts(packages) {
  return packages.map(parcel => {
    const lines = parcel.lines.map(line => JSON.stringify([
      line.lineId, line.erpInstance, line.erpSkuId, line.boxes, line.lot
    ])).sort()
    return JSON.stringify([parcel.parcelId, parcel.carrier, parcel.trackingNo,
      parcel.dispatchedAt, parcel.pickedUpAt, parcel.signedAt, lines])
  }).sort()
}

export function sameShipment(shown, bound) {
  if (!shown || !bound || !Array.isArray(shown.packages) || !Array.isArray(bound.packages) ||
      !shown.packages.length || shown.packages.length !== bound.packages.length ||
      shown.orderNo !== bound.orderNo || shown.state !== bound.state ||
      shown.orderedBoxes !== bound.orderedBoxes || shown.shippedBoxes !== bound.shippedBoxes ||
      shown.outstandingBoxes !== bound.outstandingBoxes ||
      (shown.incompleteReason ?? null) !== (bound.incompleteReason ?? null)) return false
  for (const data of [shown, bound]) {
    if (data.packages.some(parcel => !Array.isArray(parcel?.lines) || parcel.lines.some(line => !line))) return false
  }
  const expected = parcelFacts(bound.packages)
  return parcelFacts(shown.packages).every((value, index) => value === expected[index])
}

export function deliveryAction(order, entry, shipment) {
  if (!paymentReceipt(order, entry) || !provenShipment(order, shipment) ||
      shipment.state !== 'SHIPPED' || earlierShipment(shipment, false) ||
      !sameShipment(shipment, entry.confirmationShipment) ||
      !realIdentifier(entry.shipmentVersion) || entry.review != null) return ''
  if (entry.category === 'RECEIVE' && entry.canConfirm === true && !entry.canReview && entry.confirmedAt == null) return 'confirm'
  if (entry.category === 'REVIEW' && entry.canReview === true && !entry.canConfirm &&
      parseServerTime(entry.confirmedAt) >= parseServerTime(order.paidAt)) return 'review'
  return ''
}

export function validReview(score, comment) {
  return Number.isInteger(score) && score >= 1 && score <= 5 && typeof comment === 'string' && Array.from(comment).length <= 500 && !/[\uD800-\uDFFF]/u.test(comment)
}
