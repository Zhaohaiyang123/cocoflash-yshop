const supplierStates = { LOCKED: '已锁货', HELD: '已锁货', PARTIAL: '部分锁货，待核实', RELEASED: '已释放库存', SHORTAGE: '库存不足', REVIEWED: '已审核，待交仓', SUBMITTED: '已提交交仓，待仓库确认', WAREHOUSE_CONFIRMED: '仓库已接收，发货待核实' }
const orderStates = { LOCK_PENDING: '正在确认库存', LOCK_UNKNOWN: '库存情况待核实', SHORTAGE: '库存不足', RELEASE_PENDING: '正在释放库存', CANCEL_REQUESTED: '已申请取消，待确认', CANCEL_PENDING_PAYMENT_CHECK: '取消待确认，正在核对付款', PAYMENT_CHECK_PENDING: '付款情况待核实', PAYMENT_REVIEW: '付款资料待核实', REVIEW_ALLOWED: '资格已核实，待交仓', WAIT_PAY: '待付款', QUALIFICATION_HOLD: '待核实资格', PAID_PENDING_HANDOFF: '已付款，待交仓', PAID_WAIT_WAREHOUSE: '已付款，等待仓库', REFUND_PENDING: '退款待核实', REFUNDED: '已退款', CANCELLED: '已取消', HISTORIC_REVIEW: '历史原单待核实' }
const merchantStates = { SUCCESS: '收款已确认', CLOSED: '交易已关闭', UNPAID: '尚未付款' }
const refundStates = { SUCCESS: '退款已确认', PENDING: '退款处理中', PROCESSING: '退款处理中', CLOSED: '退款已关闭', FAILED: '退款失败，待处理' }
const label = (states, v, fallback) => typeof v === 'string' && Object.hasOwn(states, v) ? states[v] : fallback
export const supplierState = v => label(supplierStates, v, '状态待核实')
export const stateLabel = v => label(orderStates, v, '状态待核实')
export const merchantState = v => label(merchantStates, v, '收款状态待核实')
export const refundState = v => label(refundStates, v, '退款状态待核实')
export const safeReason = v => typeof v === 'string' && /[\u4e00-\u9fff]/.test(v) && !/[A-Z_]{3,}/.test(v) ? v : '来源信息待核实，请按原单补查'
export { shipmentText as shipping } from './shipment.mjs'
export const denied = e => e?.code === 403 || e?.response?.status === 403
