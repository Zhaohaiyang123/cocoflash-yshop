const paths = new Set([
  '/order/cocoflash/desk/orders', '/order/cocoflash/desk/search',
  '/order/cocoflash/desk/audit', '/order/cocoflash/desk/operations/exceptions',
  '/order/cocoflash/desk/retry', '/order/cocoflash/desk/exceptions/assign',
  '/order/cocoflash/after-sales/page', '/order/cocoflash/after-sales/detail',
  '/order/cocoflash/after-sales/review', '/order/cocoflash/after-sales/refund',
  '/order/cocoflash/after-sales/refresh', '/order/cocoflash/after-sales/resolve', '/order/cocoflash/shipment', '/order/cocoflash/shipment/trace'
])
const messages = new Set(['订单不存在', '原单补查正在进行', '待办不存在或已关闭'])
export function deskOwnsFeedback(config, enabled) {
  return enabled && config?.staffDeskInline === true && paths.has(String(config.url || '').split('?')[0])
}
export function deskRequestError(code, message) {
  const status = Number(code) || 0
  const text = status === 403 ? '当前账号没有操作权限，请联系管理员。'
    : messages.has(message) ? message
    : status === 0 ? '网络连接失败，请检查网络后重试。'
    : '资料暂不可查，请稍后重试。'
  const error = new Error(text)
  error.code = status
  error.displayMessage = text
  return error
}
