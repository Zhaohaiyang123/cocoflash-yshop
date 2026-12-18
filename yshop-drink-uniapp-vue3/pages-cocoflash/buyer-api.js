import { catalogApiBase } from '@/components/cocoflash/mode'
import { localApiOrigin, scopedToken, isLocalApi } from '@/components/cocoflash/catalog-logic.mjs'
const origin = () => localApiOrigin(catalogApiBase)
export const token = () => scopedToken(catalogApiBase, uni.getStorageSync('catalogTokenOrigin'), uni.getStorageSync('catalogAccessToken'))
export function clearSession() { uni.removeStorageSync('catalogTokenOrigin'); uni.removeStorageSync('catalogAccessToken'); uni.removeStorageSync('catalogMemberId') }
export function call(path, method = 'GET', data, authenticated = true) {
  if (!origin()) return Promise.reject(new Error('本地服务地址无效'))
  const access = token()
  if (authenticated && !access) return Promise.reject(new Error('请先登录'))
  return new Promise((resolve, reject) => uni.request({ url: catalogApiBase + path, method, data, header: authenticated ? { Authorization: `Bearer ${access}` } : {}, success: res => {
    if (authenticated && (res.statusCode === 401 || res.data?.code === 401)) { if (token() === access) clearSession(); return reject(new Error('登录已失效，请重新登录')) }
    if (res.statusCode !== 200 || !res.data || res.data.code !== 0) {
      const error = new Error(res.data?.msg || '请求失败，请重试')
      if (path === '/member/cocoflash/application' && method === 'POST') error.uncertain = res.statusCode >= 500 || !res.data || typeof res.data.code !== 'number'
      if (path === '/order/cocoflash/after-sales/apply' && res.statusCode === 200 && res.data?.code === 422) error.afterSaleRefused = true
      return reject(error)
    }
    resolve(res.data.data)
  }, fail: () => { const error = new Error('无法连接本地服务，请重试'); if (path === '/member/cocoflash/application' && method === 'POST') error.uncertain = true; reject(error) } }))
}
export async function login(mobile, password) {
  if (!isLocalApi(catalogApiBase)) throw new Error('本机体验登录仅在本机服务可用')
  const result = await call('/member/auth/login', 'POST', { mobile, password }, false)
  if (!result?.accessToken || !result?.userId) throw new Error('登录结果不完整')
  clearSession(); uni.setStorageSync('catalogTokenOrigin', origin()); uni.setStorageSync('catalogAccessToken', result.accessToken); uni.setStorageSync('catalogMemberId', result.userId)
}
export async function wechatLogin(phoneCode, loginCode) {
  if (!origin()?.startsWith('https://')) throw new Error('微信登录暂不可用')
  if (typeof phoneCode !== 'string' || !phoneCode || typeof loginCode !== 'string' || !loginCode) throw new Error('未完成微信授权')
  const result = await call('/member/auth/weixin-mini-app-login', 'POST', { phoneCode, loginCode }, false)
  if (!result?.accessToken || !result?.userId) throw new Error('登录结果不完整')
  clearSession()
  uni.setStorageSync('catalogTokenOrigin', origin())
  uni.setStorageSync('catalogAccessToken', result.accessToken)
  uni.setStorageSync('catalogMemberId', result.userId)
}

export function upload(filePath) {
  const access = token()
  if (!origin() || !access) return Promise.reject(new Error('请先登录'))
  return new Promise((resolve, reject) => uni.uploadFile({ url: catalogApiBase + '/member/cocoflash/proof', filePath, name: 'file', header: { Authorization: `Bearer ${access}` }, success: res => {
    let data = {}; try { data = typeof res.data === 'string' ? JSON.parse(res.data) : (res.data || {}) } catch (_) {}
    data = data && typeof data === 'object' ? data : {}
    if (res.statusCode === 401 || data.code === 401) { if (token() === access) clearSession(); return reject(new Error('登录已失效，请重新登录')) }
    if (res.statusCode !== 200 || data.code !== 0) return reject(new Error(data.msg || '上传失败，请重试'))
    const id = data.data?.id
    if (!((typeof id === 'string' && id.trim()) || (typeof id === 'number' && Number.isSafeInteger(id) && id > 0))) return reject(new Error('上传结果不完整，请重试'))
    resolve(id)
  }, fail: () => reject(new Error('上传失败，请重试')) }))
}
export async function viewProof(id, available = () => true) {
  const access = token()
  if (!access) throw new Error('请先登录')
  const result = await call(`/member/cocoflash/proof/${encodeURIComponent(id)}/ticket`, 'POST')
  if (token() !== access || !available()) throw new Error('登录状态已改变，请重试')
  const ticket = result?.ticket
  if (typeof ticket !== 'string' || !ticket.trim()) throw new Error('资料凭证无效，请重试')
  return new Promise((resolve, reject) => uni.downloadFile({
    url: `${catalogApiBase}/member/cocoflash/proof/view?ticket=${encodeURIComponent(ticket)}`,
    header: { Authorization: `Bearer ${access}` },
    success: res => {
      if (token() !== access || !available()) return reject(new Error('登录状态已改变，请重试'))
      let envelope = res.data; if (typeof envelope === 'string') { try { envelope = JSON.parse(envelope) } catch (_) {} }
      if (res.statusCode === 401 || envelope?.code === 401) { clearSession(); return reject(new Error('登录已失效，请重新登录')) }
      if (res.statusCode !== 200) return reject(new Error('资料已过期或无权查看，请重试'))
      const headers = res.header || {}
      const key = Object.keys(headers).find(k => k.toLowerCase() === 'content-type')
      const type = String(key ? headers[key] : '').split(';')[0].trim().toLowerCase()
      const fail = () => reject(new Error('无法打开资料，请重试'))
      if (type === 'image/png' || type === 'image/jpeg') return uni.previewImage({ urls: [res.tempFilePath], success: resolve, fail })
      if (type === 'application/pdf') return uni.openDocument({ filePath: res.tempFilePath, fileType: 'pdf', success: resolve, fail })
      if (type === 'application/json' || type === 'text/json' || type === 'text/html' || !type) {
        return call('/member/cocoflash/buyer').then(() => reject(new Error('资料格式不支持查看，请联系工作人员')), reject)
      }
      reject(new Error('资料格式不支持查看，请联系工作人员'))
    },
    fail: () => reject(new Error('无法打开资料，请重试'))
  }))
}
