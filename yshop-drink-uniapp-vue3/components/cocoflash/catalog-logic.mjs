// Catalog values are taken from actual SKU rows; missing is not a invented value.
export const MISSING = '__cocoflash_missing__'
export function valueOf(sku, key) {
  const value = Object.hasOwn(sku.values || {}, key) ? sku.values[key] : undefined
  return value === undefined || value === null || value === '' ? MISSING : String(value)
}
export function valuesFor(product, key) {
  return [...new Set((product.skus || []).map(sku => valueOf(sku, key)))]
}
export function matches(sku, selections) {
  return Object.entries(selections).every(([key, value]) => valueOf(sku, key) === value)
}
export function possible(product, selections, key, value) {
  if (value === MISSING || !product.dimensions?.some(d => d.key === key)) return false
  const next = { ...selections, [key]: value }
  if (Object.keys(next).length === product.dimensions.length) return !!selectedSku(product, next)
  return (product.skus || []).some(sku => matches(sku, next))
}
export function initialChoices(product) {
  const choices = {}
  for (const dimension of product.dimensions || []) {
    const values = valuesFor(product, dimension.key)
    if (values.length === 1) choices[dimension.key] = values[0]
  }
  return choices
}
function catalogId(id) {
  return typeof id === 'number' ? Number.isSafeInteger(id) && id > 0 : typeof id === 'string' && /^[1-9][0-9]*$/.test(id)
}
export function selectedSku(product, selections) {
  const keys = (product.dimensions || []).map(d => d.key)
  if (new Set(keys).size !== keys.length || Object.keys(selections).length !== keys.length ||
      keys.some(key => !key || !Object.hasOwn(selections, key) || selections[key] === MISSING)) return null
  const rows = product.skus || []
  const found = rows.filter(sku => matches(sku, selections))
  if (found.length !== 1) return null
  const sku = found[0]
  if (Object.keys(sku.values || {}).length !== keys.length || !catalogId(sku.id) ||
      (sku.originalProductId != null && !catalogId(sku.originalProductId)) ||
      rows.some(other => other !== sku && String(other.id) === String(sku.id))) return null
  return sku
}
export function matchesFilters(product, filters) {
  return (product.skus || []).some(sku => Object.entries(filters).every(([key, values]) =>
    !values.length || values.includes(valueOf(sku, key))))
}
// Facet configuration belongs to the selected mall category, not the product.
export function orderedCategories(products, configured) {
  const names = [...new Set(products.map(product => product.category).filter(Boolean))]
  if (!configured.length) return names
  const known = configured.filter(item => names.includes(item.name)).map(item => item.name)
  return [...known, ...names.filter(name => !known.includes(name))]
}
// The all-products selection has its own key and never shares a category ID.
export const ALL_CATEGORIES = 'all'
export function categoryTabs(products, configured) {
  const tabs = [{ key: ALL_CATEGORIES, label: '全部商品' }]
  for (const item of configured) {
    if (products.some(product => product.categoryId === item.id ||
        (product.categoryId == null && product.category === item.name))) {
      tabs.push({ key: 'id:' + item.id, label: item.name, id: item.id })
    }
  }
  for (const product of products) {
    if (!product.category) continue
    if (product.categoryId != null) {
      if (!tabs.some(item => item.id === product.categoryId))
        tabs.push({ key: 'id:' + product.categoryId, label: product.category, id: product.categoryId })
    } else if (!tabs.some(item => item.label === product.category && item.key !== ALL_CATEGORIES)) {
      tabs.push({ key: 'legacy:' + product.category, label: product.category })
    }
  }
  return tabs
}
export function belongsToCategory(product, selection) {
  if (selection.key === ALL_CATEGORIES) return true
  if (selection.id != null && product.categoryId != null) return product.categoryId === selection.id
  return product.categoryId == null && product.category === selection.label
}
export function configuredFacets(products, configured, category) {
  const map = new Map()
  for (const product of products) {
    const item = product.categoryId != null ? configured.find(category => category.id === product.categoryId) : configured.find(category => category.name === product.category)
    const keys = configured.length ? (item ? new Set(item.filters || []) : null) : null
    for (const dimension of product.dimensions || []) {
      if (configured.length && (!keys || !keys.has(dimension.key))) continue
      if (!map.has(dimension.key)) map.set(dimension.key, { ...dimension, values: new Set() })
      for (const sku of product.skus || []) {
        const value = valueOf(sku, dimension.key)
        if (value !== MISSING) map.get(dimension.key).values.add(value)
      }
    }
  }
  return [...map.values()].map(dimension => ({ ...dimension, values: [...dimension.values] }))
    .filter(dimension => dimension.values.length)
}
export function matchesConfiguredFilters(product, filters, configured) {
  if (configured.length) {
    const category = product.categoryId != null ? configured.find(item => item.id === product.categoryId) : configured.find(item => item.name === product.category)
    if (Object.entries(filters).some(([key, values]) => values.length && !category?.filters?.includes(key))) return false
  }
  return matchesFilters(product, filters)
}
export function availability(sku) {
  if (!sku) return '请选择完整规格'
  if (sku.availableBoxes === null || sku.availableBoxes === undefined) return '库存待查'
  if (sku.availableBoxes <= 0) return '缺货'
  if (sku.priceFen === null || sku.priceFen === undefined) return '价格待确认'
  if (!sku.buyable) return sku.reason || '暂不可购买'
  return ''
}
export function money(fen) {
  return Number.isInteger(fen) && fen >= 0 ? `¥${(fen / 100).toFixed(2)}` : '价格待确认'
}

// HTTPS is available only when the exact store base was selected at build time.
export function localApiOrigin(base, approvedHttpsBase = import.meta.env?.VITE_COCOFLASH_HTTPS_BASE || '') {
  const match = /^http:\/\/(127\.0\.0\.1|localhost|\[::1\])(?::([0-9]+))?\/app-api\/?$/.exec(base || '')
  if (match) return `http://${match[1]}${match[2] ? ':' + match[2] : ''}`
  if (!base || base !== approvedHttpsBase) return ''
  const https = /^https:\/\/([a-z0-9](?:[a-z0-9.-]*[a-z0-9])?)(?::([0-9]+))?\/app-api\/?$/.exec(base)
  if (!https || https[1] === 'localhost' || /^\d+(?:\.\d+){3}$/.test(https[1]) || https[1].includes('..')) return ''
  return `https://${https[1]}${https[2] ? ':' + https[2] : ''}`
}
export function isLocalApi(base) { return !!localApiOrigin(base, '') }

export function scopedToken(base, tokenOrigin, token) {
  const origin = localApiOrigin(base)
  return origin && tokenOrigin === origin && typeof token === 'string' ? token : ''
}

export function catalogImageUrl(base, image) {
  const origin = localApiOrigin(base)
  if (!origin || typeof image !== 'string') return ''
  const path = image.startsWith(origin + '/') ? image.slice(origin.length) : image
  if (/^\/app-api\/product\/cocoflash\/image\/[abcd]\.jpg$/.test(path) ||
      /^\/app-api\/product\/cocoflash\/material\/[0-9a-f]{32}$/.test(path)) return origin + path
  return ''
}

export function registrationMaterialUrl(base, registration) {
  const origin = localApiOrigin(base)
  if (!origin || typeof registration?.documentUrl !== 'string') return ''
  const value = registration.documentUrl
  const path = value.startsWith(origin + '/') ? value.slice(origin.length) : value
  return /^\/app-api\/product\/cocoflash\/material\/[0-9a-f]{32}$/.test(path) ? origin + path : ''
}

export function registrationMaterialType(response) {
  const headers = response?.header || {}
  const key = Object.keys(headers).find(name => name.toLowerCase() === 'content-type')
  const type = String(key ? headers[key] : '').split(';')[0].toLowerCase().trim()
  if (response?.statusCode !== 200 || typeof response.tempFilePath !== 'string' || !response.tempFilePath) return ''
  return ['image/jpeg', 'image/png', 'application/pdf'].includes(type) ? type : ''
}

export function catalogRouteAllowed(url) {
  const path = String(url || '').split('?')[0]
  return [
    '/pages/menu/menu', '/pages/order/order', '/pages/mine/mine',
    '/pages-cocoflash/account', '/pages-cocoflash/qualification',
    '/pages-cocoflash/cart', '/pages-cocoflash/checkout', '/pages-cocoflash/order-detail',
    '/pages-user/address/address', '/pages-user/address/add'
  ].includes(path)
}

export function localRequestAllowed(base, url) {
  const origin = localApiOrigin(base)
  return !!origin && typeof url === 'string' && url.startsWith(origin + '/')
}

// Only the known plain-text representation of the local public sample is supported.
export function registrationTextUrl(base, registration) {
  const origin = localApiOrigin(base)
  if (!origin || !registration || typeof registration.documentUrl !== 'string') return ''
  const path = '/app-api/product/cocoflash/demo-document'
  const url = registration.documentUrl
  if (url !== path && url !== origin + path && url !== path + '.txt' && url !== origin + path + '.txt') return ''
  return origin + path + '.txt'
}
export function validRegistrationText(response) {
  const type = String(response?.header?.['content-type'] || response?.header?.['Content-Type'] || '').toLowerCase()
  return response?.statusCode === 200 && type.startsWith('text/plain') && typeof response.data === 'string' && response.data.trim().length > 0
}

// Store-authored names may be in any language. Raw supplier keys still use the safe fallback.
export function customerProduct(product) {
  if (!product.skus?.some(sku => sku.originalProductId != null)) return product
  const dimensions = (product.dimensions || []).map(d => ({ ...d, displayLabel: d.name }))
  return { ...product, dimensions }
}

export function dimensionName(dimension) {
  if (dimension?.displayLabel) return dimension.displayLabel
  const names = { specification: '规格', color: '颜色', colour: '颜色', power: '度数', period: '周期', diameter: '直径' }
  const name = dimension?.label || dimension?.name || ''
  return /[\u3400-\u9fff]/.test(name) ? name : names[String(name).toLowerCase()] || names[String(dimension?.key || '').toLowerCase()] || '规格'
}
