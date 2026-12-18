import { localApiOrigin, scopedToken } from '../components/cocoflash/catalog-logic.mjs'
export function scope(base, origin, token, member) {
  const host = localApiOrigin(base)
  if (!host) return ''
  const authenticated = scopedToken(base, origin, token)
  return host + ':' + (authenticated && member ? 'member:' + String(member) : 'guest')
}
export function addLine(lines, item, boxes) {
  if (!item || item.skuId == null || !Number.isSafeInteger(boxes) || boxes < 1) throw new Error('盒数应为正整数')
  const incoming = { ...item, boxes, selected: true }
  if (boxes > 9999) throw new Error('盒数超过上限')
  if (lines.some(line => String(line.skuId) === String(item.skuId))) return mergeGuestLines(lines, [incoming])
  return [...lines, incoming]
}

// Prices can change with the buyer's role. Source IDs and selected options must agree.
export function sameCartSelection(prior, incoming) {
  return String(prior.productId ?? '') === String(incoming.productId ?? '') && sameOptions(prior, incoming)
}
function sameOptions(prior, incoming) {
  const a = prior.values || {}, b = incoming.values || {}
  if (Object.keys(a).length !== Object.keys(b).length ||
      !Object.keys(a).every(key => Object.hasOwn(b, key) && b[key] === a[key])) return false
  // Older carts have no dimension labels.
  if (!prior.dimensions || !incoming.dimensions) return true
  return prior.dimensions.length === incoming.dimensions.length && prior.dimensions.every(d =>
    incoming.dimensions.some(other => d.key === other.key && (d.name ?? d.label) === (other.name ?? other.label) &&
      (d.unit || '') === (other.unit || '')))
}
export function setBoxes(lines, id, boxes) {
  if (!Number.isSafeInteger(boxes) || boxes < 1 || boxes > 9999) throw new Error('盒数应为 1 到 9999 的整数')
  if(lines.some(line=>String(line.skuId)===String(id) && line.selectionReview))throw new Error('请先确认这件商品的选择状态')
  return lines.map(line => String(line.skuId) === String(id) ? { ...line, boxes } : line)
}
export function selectedLines(lines, includeDetails = false) {
  const selected = lines.filter(line => line.selected === true && !line.selectionReview)
  if (includeDetails) return selected.map(line => ({
    ...line,
    values:line.values && { ...line.values },
    dimensions:line.dimensions?.map(d => ({ ...d }))
  }))
  return selected.map(line => ({ skuId: line.skuId, boxes: line.boxes }))
}
export function validQuote(value) { return !!value && typeof value.quoteId === 'string' && !!value.snapshot && Array.isArray(value.snapshot.lines) && typeof value.snapshot.canSubmit === 'boolean' }
function amount(value) { return Number.isSafeInteger(value) && value >= 0 ? '¥' + (value / 100).toFixed(2) : '待确认' }
export function changes(previous, current) {
  if (!previous || !current) return []
  const notes = []
  if (previous.role !== current.role) notes.push('购买身份发生变化')
  if (previous.freightFen !== current.freightFen) notes.push(`运费：${amount(previous.freightFen)} → ${amount(current.freightFen)}`)
  if (previous.totalFen !== current.totalFen) notes.push(`应付：${amount(previous.totalFen)} → ${amount(current.totalFen)}`)
  for (const now of current.lines || []) {
    const old = (previous.lines || []).find(line => String(line.skuId) === String(now.skuId))
    if (!old || old.unitFen !== now.unitFen || old.boxes !== now.boxes) notes.push(`${now.displayName || '商品'}：${amount(old?.unitFen)} / ${old?.boxes ?? 0} 盒 → ${amount(now.unitFen)} / ${now.boxes} 盒`)
  }
  return notes
}
export function noOrderCreated(result) { return result?.code === 'QUOTE_CHANGED_BEFORE_ORDER' && result?.orderCreated === false }

export function quoteMatchesSelection(snapshot, selected) {
  if (!Array.isArray(snapshot?.lines) || !Array.isArray(selected) || !selected.length || snapshot.lines.length !== selected.length) return false
  const seen = new Set()
  return selected.every(item => {
    const id = String(item.skuId)
    if (seen.has(id)) return false
    seen.add(id)
    const matches = snapshot.lines.filter(line => String(line.skuId) === id)
    if (matches.length !== 1 || matches[0].boxes !== item.boxes) return false
    // Legacy carts can lack some fields. Every supplied fact must match the quote.
    const line = matches[0]
    if (item.productId != null && String(item.productId) !== String(line.productId)) return false
    if (item.values == null) return true
    return line.values != null && sameOptions(item, line)
  })
}
export function noOrderResult(result) {
  if (result?.orderCreated !== false) return ''
  if (result.code === 'QUOTE_CHANGED_BEFORE_ORDER') return 'changed'
  if (result.code === 'NATIVE_ORDER_UNAVAILABLE') return 'unavailable'
  return ''
}

// A SKU can be quoted once only; mixed choices stay out until explicitly reviewed.
export function mergeGuestLines(memberLines, guestLines) {
  if (!Array.isArray(memberLines) || !Array.isArray(guestLines)) throw new Error('购物车资料不完整，请重试')
  const merged=[]
  const parts=line=>{
    if (!line || line.skuId == null || !Number.isSafeInteger(line.boxes) || line.boxes<1 || line.boxes>9999) throw new Error('购物车商品数量异常，请重新核对')
    if (line.selectionReview) {
      const r=line.selectionReview
      if (![r.selectedBoxes,r.unselectedBoxes,r.unknownBoxes].every(n=>Number.isSafeInteger(n)&&n>=0) || r.selectedBoxes+r.unselectedBoxes+r.unknownBoxes!==line.boxes) throw new Error('购物车选择状态异常，请重新核对')
      return {...r}
    }
    return {selectedBoxes:line.selected===true?line.boxes:0,unselectedBoxes:line.selected===false?line.boxes:0,unknownBoxes:typeof line.selected==='boolean'?0:line.boxes}
  }
  for(const line of [...memberLines,...guestLines]) {
    const incoming=parts(line), id=String(line.skuId), index=merged.findIndex(x=>String(x.skuId)===id)
    if(index<0){
      const selected=incoming.selectedBoxes===line.boxes
      const needsReview=!!line.selectionReview || incoming.unknownBoxes>0 || (incoming.selectedBoxes>0 && incoming.unselectedBoxes>0)
      merged.push({...line,selected:needsReview?false:selected,...(needsReview?{selectionReview:incoming}:{})})
      continue
    }
    const prior=merged[index], before=parts(prior)
    if(!sameCartSelection(prior,line))throw new Error('同规格商品资料不一致，请移除后重新选择')
    const boxes=prior.boxes+line.boxes
    if(!Number.isSafeInteger(boxes)||boxes>9999)throw new Error('盒数超过上限')
    const counts={selectedBoxes:before.selectedBoxes+incoming.selectedBoxes,unselectedBoxes:before.unselectedBoxes+incoming.unselectedBoxes,unknownBoxes:before.unknownBoxes+incoming.unknownBoxes}
    const needsReview=!!prior.selectionReview || !!line.selectionReview || counts.unknownBoxes>0 || (counts.selectedBoxes>0 && counts.unselectedBoxes>0)
    const next={...prior,boxes,selected:!needsReview && counts.selectedBoxes===boxes}
    if(!prior.dimensions && line.dimensions)next.dimensions=line.dimensions
    if(needsReview)next.selectionReview=counts;else delete next.selectionReview
    merged[index]=next
  }
  return merged
}
export function resolveSelection(line, selected) {
  if(!line?.selectionReview || typeof selected!=='boolean')throw new Error('请重新核对商品')
  const r=line.selectionReview
  if(!Number.isSafeInteger(line.boxes) || line.boxes<1 || line.boxes>9999 || ![r.selectedBoxes,r.unselectedBoxes,r.unknownBoxes].every(n=>Number.isSafeInteger(n)&&n>=0) || r.selectedBoxes+r.unselectedBoxes+r.unknownBoxes!==line.boxes)throw new Error('购物车选择状态异常，请重新核对')
  const next={...line,selected};delete next.selectionReview;return next
}
