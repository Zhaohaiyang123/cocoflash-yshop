// Only pages delivered for the single-store console are presented in this mode.
// The input is already filtered by the server for the signed-in employee.
const pages = new Set([
  'mall/product/storeProduct/index', 'mall/store/shop/index',
  'mall/order/cocoflash/desk/index', 'mall/order/cocoflash/afterSales/index', 'mall/order/cocoflash/finance/index',
  'mall/order/cocoflash/hold/index', 'mall/order/cocoflash/rule/index',
  'member/cocoflash/qualification/index', 'mall/member/user/index',
  'system/user/index', 'system/role/index', 'system/menu/index', 'system/dept/index'
])
export function filterCocoMenus(routes, permissions = []) {
  return routes.flatMap((route) => {
    if (route.children?.length) {
      const children = filterCocoMenus(route.children, permissions)
      return children.length ? [{ ...route, children }] : []
    }
    const component = (route.component || '').split('?')[0].replace(/^\/+/, '')
    if (component === 'mall/order/cocoflash/afterSales/index' && !permissions.includes('*:*:*') && !permissions.includes('cocoflash:after-sale:query')) return []
    if (component === 'mall/store/shop/index' && !permissions.includes('*:*:*') && !permissions.includes('store:shop:update')) return []
    return pages.has(component) ? [{ ...route }] : []
  })
}
export function hasCatalog(routes) {
  return routes.some((route) => (route.component || '').split('?')[0].replace(/^\/+/, '') === 'mall/product/storeProduct/index' || hasCatalog(route.children || []))
}
export function firstCocoPath(routes, parent = '') {
  for (const route of routes) {
    if (route.visible === false) continue
    const path = route.path.startsWith('/') ? route.path : `${parent.replace(/\/$/, '')}/${route.path}`
    if (route.children?.length) {
      const child = firstCocoPath(route.children, path)
      if (child) return child
    } else if (pages.has((route.component || '').split('?')[0].replace(/^\/+/, ''))) return path
  }
  return null
}

export function findCocoPath(routes, component, parent = '') {
  for (const route of routes) {
    if (route.visible === false) continue
    const path = route.path.startsWith('/') ? route.path : `${parent.replace(/\/$/, '')}/${route.path}`
    if (route.children?.length) {
      const child = findCocoPath(route.children, component, path)
      if (child) return child
    } else if ((route.component || '').split('?')[0].replace(/^\/+/, '') === component && pages.has(component)) return path
  }
  return null
}

// Hide duplicate sidebar entries only; the original authorized routes stay registered.
export function hideCocoShortcuts(routes, shortcuts, parent = '') {
  return routes.flatMap((route) => {
    const path = route.path.startsWith('/') ? route.path : `${parent.replace(/\/$/, '')}/${route.path}`
    if (shortcuts.includes(path) || path === '/index') return []
    if (route.children?.length) {
      const children = hideCocoShortcuts(route.children, shortcuts, path)
      return children.length ? [{ ...route, children }] : []
    }
    return [{ ...route }]
  })
}
