import { dimensionName } from '../components/cocoflash/catalog-logic.mjs'
import { parseServerTime } from './order-logic.mjs'
export const reasons = [{code:'QUALITY',label:'质量问题'},{code:'WRONG_ITEM',label:'发错货'},{code:'DAMAGED',label:'商品破损'},{code:'MISSING',label:'少件'},{code:'LOST',label:'物流丢失'},{code:'SELLER_UNABLE',label:'商家无法发货'},{code:'PERSONAL',label:'个人原因'}]
export function specification(values, dimensions = []) { return Object.entries(values || {}).map(([key,value]) => { const dimension=dimensions.find(x=>x.key===key); const label=dimensionName(dimension || {key}); return `${label}${dimension?.unit ? ' ('+dimension.unit+')' : ''}: ${value}` }).join(' · ') }
export function autoActionText(outcome) { return ({STOPPED_RELEASED:'已停止发货并释放原锁定库存',INTERCEPT_PENDING:'包裹拦截待确认'})[outcome] || '处理结果待核实' }
export function mixedShipmentNotice(item, order, shipment) { if (item?.state !== 'AUTO_STOP_PENDING' || !shipment || shipment.incompleteReason || shipment.state === 'UNKNOWN') return ''; const requested=new Set((item.lines || []).map(x=>x.lineId)); return (order?.lines || []).some(line=>{if(!requested.has(line.lineId))return false; const sent=(shipment.packages || []).flatMap(p=>p.lines || []).filter(x=>x.lineId===line.lineId).reduce((n,x)=>n+x.boxes,0);return sent>0 && sent<line.boxes}) ? '此商品部分已发出，停发数量如何分配仍待核实，请刷新进度。' : '' }

const states = new Set(['WAIT_STAFF','WAIT_ERP','WAIT_RETURN','READY_REFUND','REFUND_PENDING','REFUND_FAILED','REFUNDED','DECLINED','AUTO_STOP_PENDING'])
const money = n => Number.isSafeInteger(n) && n >= 0
const tuple = line => JSON.stringify([line.lineId, line.parcelId || '', line.boxes])
const sameLines = (a,b) => a.length === b.length && a.map(tuple).sort().every((v,i)=>v===b.map(tuple).sort()[i])
const bool = value => value === true || value === 1 ? true : value === false || value === 0 ? false : null

export function validCase(item, orderNo, order) {
  const d=item?.decision
  return !!item && item.orderNo===orderNo && typeof item.afterSaleNo==='string' && !!item.afterSaleNo && typeof item.requestKey==='string' && !!item.requestKey && typeof item.refundNo==='string' && typeof item.remedy==='string' && typeof item.reasonCode==='string' && typeof item.details==='string' && Array.isArray(item.lines) && item.lines.length>0 && item.lines.every(x=>x && typeof x.lineId==='string' && Number.isSafeInteger(x.boxes) && x.boxes>0 && (x.parcelId==null || typeof x.parcelId==='string')) && !!d && typeof d.version==='string' && /^(0|[1-9][0-9]*)$/.test(d.version) && ['PENDING_REVIEW','DECLINED','AWAIT_RETURN','READY','PROCESSING','SUCCESS','FAILED','VERIFY'].includes(d.status) && typeof d.statusText==='string' && !!d.statusText && typeof d.refundText==='string' && !!d.refundText && (d.refundNo===null || (typeof d.refundNo==='string' && !!d.refundNo && d.refundNo===item.refundNo)) && (d.reason===null || typeof d.reason==='string') && (d.receiptEventId===null || typeof d.receiptEventId==='string') && (d.amountFen===null || money(d.amountFen)) && Array.isArray(d.actions) && d.actions.includes('CHECK') && new Set(d.actions).size===d.actions.length && d.actions.every(x=>['CHECK','TRACK'].includes(x)) && (d.status==='AWAIT_RETURN' || !d.actions.includes('TRACK'))
}
export function matchesRequest(item, payload) {
  return item.requestKey === payload.requestKey && item.orderNo === payload.orderNo && item.remedy === payload.requestedRemedy && item.reasonCode === payload.reasonCode && item.details === payload.details && (payload.sealed == null ? item.sealed == null : bool(item.sealed) === payload.sealed) && sameLines(item.lines,payload.lines)
}
export function makeRequest(orderNo, requestKey, remedy, reason, details, sealed, lines) {
  return {orderNo, requestKey, requestedRemedy:remedy, reasonCode:reason, details:details || '', sealed:reason === 'PERSONAL' ? sealed : null, lines:lines.map(({lineId,boxes,parcelId})=>({lineId,boxes,parcelId:parcelId || null}))}
}
export function sameCaseIdentity(a,b) {
  return a.afterSaleNo===b.afterSaleNo && a.requestKey===b.requestKey && a.orderNo===b.orderNo && a.remedy===b.remedy && a.reasonCode===b.reasonCode && a.details===b.details && bool(a.sealed)===bool(b.sealed) && a.reservedFen===b.reservedFen && a.refundNo===b.refundNo && a.simulated===b.simulated && parseServerTime(a.createdAt)===parseServerTime(b.createdAt) && sameLines(a.lines,b.lines)
}
export function validPending(p,order) {
  if (!p || p.orderNo!==order.orderNo || typeof p.requestKey!=='string' || !/^[A-Za-z0-9_-]{8,128}$/.test(p.requestKey)) return false
  if (!['REFUND_ONLY','RETURN_REFUND'].includes(p.requestedRemedy) || !reasons.some(x=>x.code===p.reasonCode) || typeof p.details !== 'string' || p.details.length > 500) return false
  if (p.reasonCode==='PERSONAL' ? typeof p.sealed!=='boolean' : p.sealed != null) return false
  if (!Array.isArray(p.lines) || !p.lines.length) return false
  const seen=new Set(), totals=new Map()
  for (const x of p.lines) {
    const original=order.lines?.find(l=>l.lineId===x.lineId), key=JSON.stringify([x.lineId,x.parcelId || ''])
    if (!original || seen.has(key) || !Number.isSafeInteger(x.boxes) || x.boxes<1 || !(x.parcelId==null || typeof x.parcelId==='string')) return false
    seen.add(key); totals.set(x.lineId,(totals.get(x.lineId)||0)+x.boxes)
    if (totals.get(x.lineId)>original.boxes) return false
  }
  return true
}
