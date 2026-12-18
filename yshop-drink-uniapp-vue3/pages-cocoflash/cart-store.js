import { catalogApiBase } from '@/components/cocoflash/mode'
import { scope, addLine, mergeGuestLines } from './cart-logic.mjs'
import { isOriginalOrderNo } from './order-logic.mjs'
import { scopedToken } from '@/components/cocoflash/catalog-logic.mjs'
function key() { const s = scope(catalogApiBase, uni.getStorageSync('catalogTokenOrigin'), uni.getStorageSync('catalogAccessToken'), uni.getStorageSync('catalogMemberId')); return s && 'cocoflash-cart:' + s }
export function cartScope() { return key() }
function guestKey() { const s=scope(catalogApiBase,'','',null);return s && 'cocoflash-cart:'+s }
function recordAt(k) {
  const data=k && uni.getStorageSync(k)
  if(Array.isArray(data))return {lines:data,restored:[],submitted:[],retained:[],blocked:{},imports:[],transfer:null}
  return {lines:Array.isArray(data?.lines)?data.lines:[],restored:Array.isArray(data?.restored)?data.restored:[],submitted:Array.isArray(data?.submitted)?data.submitted:[],retained:Array.isArray(data?.retained)?data.retained:[],blocked:data?.blocked && typeof data.blocked==='object'?data.blocked:{},imports:Array.isArray(data?.imports)?data.imports:[],transfer:data?.transfer || null}
}
function cartRecord() { return recordAt(key()) }

export function readBlocked() { return cartRecord().blocked }
export function markShortages(shortages) {
  const k=key(), data=cartRecord(); if(!k || !Array.isArray(shortages)) return
  const blocked={...data.blocked}
  for(const item of shortages) if(item?.skuId != null && Number.isSafeInteger(item.missingBoxes) && item.missingBoxes > 0) blocked[String(item.skuId)]='库存不足，请重新核对'
  uni.setStorageSync(k,{...data,blocked})
}
export function reconcileBlockedQuote(quote, requested) {
  const k=key(), data=cartRecord(); if(!k || !Array.isArray(requested) || !Array.isArray(quote?.snapshot?.lines)) return
  const blocked={...data.blocked}
  for(const request of requested) {
    const matches=quote.snapshot.lines.filter(line=>String(line.skuId)===String(request.skuId))
    const line=matches[0]
    if(matches.length!==1 || line.boxes!==request.boxes) continue
    if(line.buyable===true) delete blocked[String(request.skuId)]
    else blocked[String(request.skuId)]=line.reason || '暂时不能购买，请重新核对'
  }
  uni.setStorageSync(k,{...data,blocked})
}
export function readCart() { return cartRecord().lines }
export function writeCart(lines) { const k = key(); if (!k) throw new Error('本地服务地址无效'); const data = cartRecord(); if(k===guestKey() && data.transfer)throw new Error('访客选货正在转入，请登录原账号完成'); uni.setStorageSync(k, { ...data, lines }) }
export function restoreCancelledOrder(order) {
  const k = key(), data = cartRecord()
  if (!k || !uni.getStorageSync('catalogMemberId') || !scopedToken(catalogApiBase, uni.getStorageSync('catalogTokenOrigin'), uni.getStorageSync('catalogAccessToken'))) throw new Error('请先登录')
  if (!['CANCELLED','REFUNDED'].includes(order?.state) || !order.orderNo || !Array.isArray(order.lines) || !order.lines.length) throw new Error('订单尚未确认取消')
  if (data.restored.includes(order.orderNo)) return false
  if (order.lines.some(line => !line.lineId || line.skuId == null || !Number.isSafeInteger(line.boxes) || line.boxes < 1) || new Set(order.lines.map(x => x.lineId)).size !== order.lines.length || new Set(order.lines.map(x => String(x.skuId))).size !== order.lines.length) throw new Error('订单原明细不完整')
  let lines = data.lines
  const pending = readIntent()
  const alreadyInCart = data.retained.includes(order.orderNo) || (pending?.orderNo === order.orderNo && !data.submitted.includes(order.orderNo))
  if (!alreadyInCart) for (const item of order.lines) lines = addLine(lines, { skuId: item.skuId, productId: item.productId, displayName: item.displayName, values: item.values, unitFen: item.unitFen }, item.boxes)
  uni.setStorageSync(k, { ...data, lines, restored: [...data.restored, order.orderNo] })
  return true
}
export function retainCancelledIntent(order) {
  const k=key(), data=cartRecord(), intent=readIntent()
  if (!k || order?.state!=='CANCELLED' || !isOriginalOrderNo(order.orderNo) ||
      intent?.orderNo!==order.orderNo || data.submitted.includes(order.orderNo)) return false
  if (!data.retained.includes(order.orderNo))
    uni.setStorageSync(k,{...data,retained:[...data.retained,order.orderNo]})
  if (readIntent()?.orderNo===order.orderNo) clearIntent()
  return true
}
export function markSubmitted(order) {
  const k = key(), data = cartRecord(), intent = readIntent()
  if (!k || !intent || intent.orderNo !== order?.orderNo || (data.submitted.includes(order.orderNo) || data.retained.includes(order.orderNo))) return false
  if (!['WAIT_PAY','PAID','PAID_HOLD','PAID_PENDING_HANDOFF','PAID_WAIT_WAREHOUSE','QUALIFICATION_HOLD'].includes(order.state) || !Array.isArray(order.lines) || !order.lines.length || order.lines.some(x => !x.lineId || x.skuId == null || !Number.isSafeInteger(x.boxes) || x.boxes < 1) || new Set(order.lines.map(x => x.lineId)).size !== order.lines.length || new Set(order.lines.map(x => String(x.skuId))).size !== order.lines.length) return false
  const snapshot = intent.cartSnapshot
  const unchanged = Array.isArray(snapshot) && snapshot.length === order.lines.length && order.lines.every(item => {
    const original = snapshot.find(x => String(x.skuId) === String(item.skuId))
    const current = data.lines.find(x => String(x.skuId) === String(item.skuId))
    return original && original.boxes === item.boxes && current && current.selected && !current.selectionReview && current.boxes === original.boxes
  })
  if (!unchanged) { uni.setStorageSync(k, { ...data, retained: [...data.retained, order.orderNo] }); return true }
  let lines = data.lines
  for (const item of order.lines) lines = lines.filter(line => String(line.skuId) !== String(item.skuId))
  uni.setStorageSync(k, { ...data, lines, submitted: [...data.submitted, order.orderNo] })
  return true
}
function restoreIntentKey(orderNo) { const k = key(); return k && isOriginalOrderNo(orderNo) ? k + ':restore:' + orderNo : '' }
export function readRestoreIntent(orderNo) { const k = restoreIntentKey(orderNo); return k && uni.getStorageSync(k) || null }
export function writeRestoreIntent(orderNo, value) { const k = restoreIntentKey(orderNo); if (!k) throw new Error('订单编号无效'); uni.setStorageSync(k, value) }
export function clearRestoreIntent(orderNo) { const k = restoreIntentKey(orderNo); if (k) uni.removeStorageSync(k) }
export function wasRetained(orderNo) { return cartRecord().retained.includes(orderNo) }
export function wasSubmitted(orderNo) { const data = cartRecord(); return data.submitted.includes(orderNo) || data.retained.includes(orderNo) }
export function wasRestored(orderNo) { return cartRecord().restored.includes(orderNo) }
export function addToCart(item, boxes) { const lines = addLine(readCart(), item, boxes); writeCart(lines); return lines }
export function intentKey() { const k = key(); return k && k + ':submission' }
export function readIntent() { const k = intentKey(); return k && uni.getStorageSync(k) || null }
export function clearIntent() { const k = intentKey(); if (k) uni.removeStorageSync(k) }
export function writeIntent(intent) { const k = intentKey(); if (!k) throw new Error('本地服务地址无效'); uni.setStorageSync(k, intent) }
export function readGuestCart() { return recordAt(guestKey()).lines }
export function importGuestCart() {
  const guest=guestKey(), target=key()
  if (!guest || !target || target===guest || !scopedToken(catalogApiBase,uni.getStorageSync('catalogTokenOrigin'),uni.getStorageSync('catalogAccessToken')) || !uni.getStorageSync('catalogMemberId')) throw new Error('请先登录')
  const source=recordAt(guest), destination=recordAt(target)
  if(!source.lines.length)return destination.lines
  if(source.transfer && (typeof source.transfer.id!=='string' || source.transfer.target!==target))throw new Error('已有未完成转入，请登录原账号继续')
  const transfer=source.transfer || {id:'transfer-'+Date.now().toString(36)+'-'+Math.random().toString(36).slice(2)+Math.random().toString(36).slice(2),target}
  if(destination.imports.includes(transfer.id)) {
    try{uni.removeStorageSync(guest)}catch{throw new Error('选货已保存，请再点一次完成转入')}
    return destination.lines
  }
  const lines=mergeGuestLines(destination.lines,source.lines)
  if(key()!==target)throw new Error('账号已变化，请重新确认')
  if(!source.transfer){try{uni.setStorageSync(guest,{...source,transfer})}catch{throw new Error('访客选货暂未转入，请重试')}}
  if(key()!==target)throw new Error('账号已变化，请登录原账号继续')
  const blocked={...source.blocked,...destination.blocked}
  try{uni.setStorageSync(target,{...destination,lines,blocked,imports:[...destination.imports,transfer.id]})}catch{throw new Error('转入未完成，请用当前账号重试')}
  try{uni.removeStorageSync(guest)}catch{throw new Error('选货已保存，请再点一次完成转入')}
  return lines
}
