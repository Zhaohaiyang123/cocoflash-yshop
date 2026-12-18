const statuses = new Set(['PENDING_REVIEW', 'DECLINED', 'AWAIT_RETURN', 'READY', 'PROCESSING', 'SUCCESS', 'FAILED', 'VERIFY'])
const actions = new Set(['REVIEW_DECLINE', 'REVIEW_RETURN', 'REVIEW_REFUND', 'RESOLVE', 'REFUND', 'CHECK', 'VERIFY_SIGNATURE'])
const decimal = value => typeof value === 'string' && /^(0|[1-9][0-9]*)$/.test(value)
const nullableString = value => value === null || typeof value === 'string'

export function validDecision(d) {
  return !!d && typeof d === 'object' && decimal(d.version) && statuses.has(d.status) &&
    typeof d.statusText === 'string' && typeof d.refundText === 'string' && nullableString(d.refundNo) &&
    (d.amountFen === null || Number.isSafeInteger(d.amountFen) && d.amountFen >= 0) &&
    nullableString(d.reason) && (d.receiptEventId === null || decimal(d.receiptEventId)) &&
    Array.isArray(d.actions) && d.actions.every(a => actions.has(a)) && new Set(d.actions).size === d.actions.length
}

function signature(d) {
  return JSON.stringify([d.version, d.status, d.statusText, d.refundText, d.refundNo, d.amountFen,
    d.reason, [...d.actions].sort(), d.receiptEventId])
}

// Each entry keeps the last trusted decision and a conservative hold until an
// explicit, valid recovery read. Versions are compared without numeric rounding.
export function createDecisionStore(storage = null) {
  const entries = new Map()
  const key = row => JSON.stringify([row.orderNo, row.afterSaleNo])
  function read(row) {
    const k = key(row)
    if (!entries.has(k) && storage) {
      try {
        const saved = JSON.parse(storage.getItem('cocoflash-decision:' + k) || 'null')
        if (saved && (saved.refundNo === null || typeof saved.refundNo === 'string'))
          entries.set(k, { decision: null, reference: saved.refundNo, held: true })
      } catch { entries.set(k, { decision: null, reference: null, held: true }) }
    }
    return entries.get(k) || null
  }
  function save(k, entry) {
    entries.set(k, entry)
    try { if (entry.held) storage?.setItem('cocoflash-decision:' + k, JSON.stringify({ refundNo: entry.reference || null })); else storage?.removeItem('cocoflash-decision:' + k) } catch { /* Memory still holds the case. */ }
  }
  function accept(row, { recovery = false } = {}) {
    if (!row || typeof row.orderNo !== 'string' || !row.orderNo || typeof row.afterSaleNo !== 'string' || !row.afterSaleNo) return null
    const k = key(row), previous = read(row), d = row.decision
    const hold = () => {
      const entry = { decision: previous?.decision || null, reference: previous?.reference || previous?.decision?.refundNo || null, held: true }
      save(k, entry)
      return entry
    }
    if (!validDecision(d)) return hold()
    const old = previous?.decision
    if (old) {
      const order = BigInt(d.version) - BigInt(old.version)
      if (order < 0n) return previous
    if ((previous?.reference || old?.refundNo) && (previous?.reference || old?.refundNo) !== d.refundNo) return hold()
      if (order === 0n && signature(d) !== signature(old)) return hold()
    }
    if ((previous?.reference || old?.refundNo) && (previous?.reference || old?.refundNo) !== d.refundNo) return hold()
    const entry = { decision: { version: d.version, status: d.status, statusText: d.statusText, refundText: d.refundText, refundNo: d.refundNo, amountFen: d.amountFen, reason: d.reason, actions: [...d.actions], receiptEventId: d.receiptEventId }, reference: d.refundNo || previous?.reference || null, held: !!previous?.held && !recovery }
    save(k, entry)
    return entry
  }
  return { read, accept }
}
