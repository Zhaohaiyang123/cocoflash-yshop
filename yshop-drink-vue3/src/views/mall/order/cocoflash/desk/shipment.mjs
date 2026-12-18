const validCount = n => Number.isSafeInteger(n) && n >= 0
// A label is not a dispatch. A counted parcel needs its actual timestamp, waybill and lines.
export function shipmentEvidence(s) {
  const packages = Array.isArray(s?.packages) ? s.packages : []
  const frequencies = new Map(), parcelIds = new Map()
  for (const p of packages) { const id = typeof p?.parcelId === 'string' ? p.parcelId.trim() : ''; if (id) parcelIds.set(id, (parcelIds.get(id) || 0) + 1) }
  for (const p of packages) { const t = typeof p?.trackingNo === 'string' ? p.trackingNo.trim() : ''; if (t) frequencies.set(t, (frequencies.get(t) || 0) + 1) }
  const confirmed = packages.filter(p => {
    const tracking = typeof p?.trackingNo === 'string' ? p.trackingNo.trim() : ''
    const id = typeof p?.parcelId === 'string' ? p.parcelId.trim() : ''
    if (!tracking || !id || parcelIds.get(id) !== 1 || !Number.isSafeInteger(p.dispatchedAt) || p.dispatchedAt <= 0 || frequencies.get(tracking) !== 1 || !Array.isArray(p.lines) || !p.lines.length || p.lines.some(l => !Number.isSafeInteger(l.boxes) || l.boxes <= 0)) return false
    return true
  })
  const boxes = confirmed.reduce((n, p) => n + p.lines.reduce((sum, l) => sum + l.boxes, 0), 0)
  const consistent = Array.isArray(s?.packages) && confirmed.length === packages.length && validCount(s?.orderedBoxes) && validCount(s?.shippedBoxes) && validCount(s?.outstandingBoxes) && boxes === s.shippedBoxes && s.shippedBoxes + s.outstandingBoxes === s.orderedBoxes
  return { confirmed, boxes, consistent, missingLot: confirmed.some(p => p.lines.some(l => !String(l.lot || '').trim())) }
}
export function shipmentText(s) {
  if (!s) return '发货信息待核实'
  const e = shipmentEvidence(s)
  if (!e.consistent) return e.boxes ? '已有发货记录，数量待核实' : '发货数量待核实'
  if (!e.boxes) return '暂无已确认发货'
  return `已发 ${e.boxes} / ${s.orderedBoxes} 盒，待发 ${s.outstandingBoxes} 盒`
}
export function orderStateWithShipment(state, s, fallback) {
  const evidence = shipmentEvidence(s)
  return evidence.boxes > 0 && ['PAID_PENDING_HANDOFF', 'PAID_WAIT_WAREHOUSE'].includes(state) ? (evidence.consistent ? '已付款 · 已有发货记录' : '已付款 · 已有发货记录，数量待核实') : fallback(state)
}
// Only classify trusted error types; never render supplier-provided text.
export function shipmentFailureMessage(error) {
  const status = error?.response?.status ?? error?.code
  if (status === 403 || status === '403') return '当前账号没有包裹查询权限，请联系管理员。'
  if (status === 0 || status === 'ERR_NETWORK' || status === 'ECONNABORTED') return '网络连接失败，请检查网络后重试。'
  if ((typeof status === 'number' || /^\d+$/.test(String(status))) && Number(status) >= 400) return '包裹服务暂时不可用，请稍后重试。'
  return ''
}
// Invalidating the generation prevents an old response from changing a newly opened drawer.
export function createShipmentRefresh({ current, fetchResult, apply, status }) {
  let generation = 0
  return {
    invalidate() { generation++ },
    async refresh(orderNo) {
      const ticket = ++generation
      status('loading')
      try {
        const result = await fetchResult(orderNo)
        if (ticket !== generation || current() !== orderNo) return
        if (!result || result.orderNo !== orderNo) throw new Error('order mismatch')
        apply(result)
        status('ready')
      } catch (error) {
        if (ticket === generation && current() === orderNo) status('error', shipmentFailureMessage(error))
      }
    }
  }
}

export function keepShipmentEvidence(previous, incoming) {
  if (!incoming?.incompleteReason || !previous) return incoming
  const before = shipmentEvidence(previous), after = shipmentEvidence(incoming)
  const previousTracking = new Set(before.confirmed.map(p => p.trackingNo))
  const nextTracking = new Set(after.confirmed.map(p => p.trackingNo))
  const lostDetail = before.confirmed.some(old => {
    const next = after.confirmed.find(p => p.trackingNo === old.trackingNo)
    if (!next || old.parcelId !== next.parcelId || old.dispatchedAt !== next.dispatchedAt) return true
    if (['pickedUpAt', 'signedAt'].some(key => old[key] != null && old[key] !== next[key])) return true
    return old.lines.some(line => !next.lines.some(n => n.lineId === line.lineId && n.boxes === line.boxes && (!line.lot || n.lot === line.lot)))
  })
  if (before.consistent && before.boxes > 0 && (!after.consistent || after.boxes < before.boxes || [...previousTracking].some(t => !nextTracking.has(t)) || lostDetail)) {
    return { ...previous, incompleteReason: incoming.incompleteReason }
  }
  return incoming
}
