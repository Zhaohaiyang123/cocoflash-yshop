import { isOriginalOrder, formatServerTime, canStartPayment, orderReason, orderMessageTone, parseServerTime, showShipment } from '../../pages-cocoflash/order-logic.mjs'

export const filters = [
  { key:'ALL', label:'全部订单', icon:'orders' },
  { key:'PAY', label:'待付款', icon:'wallet' },
  { key:'SHIP', label:'待发货', icon:'parcel' },
  { key:'RECEIVE', label:'待收货', icon:'truck' },
  { key:'REVIEW', label:'待评价', icon:'review' },
  { key:'AFTER_SALE', label:'退款售后', icon:'refund' },
  { key:'CLOSED', label:'已关闭', icon:'close' }
]

// switchTab drops query parameters. Consume the selection once on the matching tab.
let pending
export function switchOrders(uni, scope, filter) {
  const request = pending = { scope, filter }
  uni.switchTab({ url:'/pages/order/order', fail() { if (pending === request) pending = null } })
}
export function takeFilter(scope) {
  const request = pending
  pending = null
  return request?.scope === scope ? request?.filter : null
}

export function centerPath(page, pageSize, filter, query) {
  return `/order/cocoflash/center?page=${page}&pageSize=${pageSize}&filter=${filter}&q=${encodeURIComponent(query.trim())}`
}

export function readCenter(data, page, pageSize) {
  const { list, total, counts } = data || {}
  const count = n => Number.isSafeInteger(n) && n >= 0
  if (!count(total) || !Array.isArray(list) || list.length !== Math.min(pageSize, Math.max(total - (page - 1) * pageSize, 0))
      || filters.some(({ key }) => !count(counts?.[key]))
      || list.some(row => !isOriginalOrder(row?.order) || !row.statusText)
      || new Set(list.map(row => row.order.orderNo)).size !== list.length) {
    throw new Error('订单列表返回不完整，请重试')
  }
  return data
}

export function cardInfo(entry) {
  const { order, category, payment } = entry
  const reference = typeof payment?.transactionId === 'string' ? payment.transactionId.trim().toLowerCase() : ''
  const paid = ['SHIP','RECEIVE','REVIEW','DONE','CLOSED'].includes(category)
    && showShipment(order) && order.canPay !== true && payment?.channel === 'LOCAL_SIMULATOR'
    && !['', 'null', 'undefined', 'none', '-', '0'].includes(reference)
    && parseServerTime(payment.paidAt) === parseServerTime(order.paidAt)
    && Number.isSafeInteger(payment.amountFen) && payment.amountFen > 0 && payment.amountFen === order.snapshot?.totalFen
  const canPay = category === 'PAY' && !payment && order.paidAt == null && canStartPayment(order, order.serverNow)
  const boxes = order.lines?.length && order.lines.every(line => Number.isSafeInteger(line.boxes) && line.boxes > 0)
    ? order.lines.reduce((sum, line) => sum + line.boxes, 0) : null
  const hint = canPay ? formatServerTime(order.paymentDeadline).slice(5,16) + ' 前付款'
    : entry.hasAfterSale ? '有售后记录' : entry.canReview ? '已确认收货' : orderReason(order)
  const hintTone = orderMessageTone(order,entry,hint)
  const duplicate = hintTone === 'positive' && hint === entry.statusText
  const action = canPay ? '去付款' : entry.canReview ? '去评价'
    : entry.hasAfterSale ? '售后进度' : category === 'RECEIVE' ? '查看物流' : '订单详情'
  return {
    date:formatServerTime(entry.createdAt).slice(0,10).replace(/-/g,'.'),
    statusTone:canPay ? 'unpaid' : orderMessageTone(order,entry,entry.statusText) || (category === 'CHECK' ? 'neutral' : ''),
    hintTone, hint:duplicate || hintTone === 'unverified' ? '' : hint,
    label:paid ? '模拟实付' : category === 'PAY' ? '应付' : '合计',
    amount:paid ? payment.amountFen : order.snapshot?.totalFen, boxes, action, canPay
  }
}
