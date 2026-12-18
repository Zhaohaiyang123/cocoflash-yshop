import { cartScope } from './cart-store'
const key = () => { const scope = cartScope(); return scope && scope + ':selected-address' }
export function selectOwnAddress(id) { const k = key(); if (!k) throw new Error('请先登录'); uni.setStorageSync(k, String(id)) }
export function takeOwnAddress() { const k = key(); if (!k) return ''; const id = uni.getStorageSync(k); uni.removeStorageSync(k); return id || '' }
