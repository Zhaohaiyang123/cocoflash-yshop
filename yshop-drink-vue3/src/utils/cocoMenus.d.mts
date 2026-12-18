export function filterCocoMenus(routes: AppCustomRouteRecordRaw[], permissions?: string[]): AppCustomRouteRecordRaw[]
export function hasCatalog(routes: AppCustomRouteRecordRaw[]): boolean
export function firstCocoPath(routes: AppCustomRouteRecordRaw[], parent?: string): string | null
export function findCocoPath(routes: AppCustomRouteRecordRaw[], component: string, parent?: string): string | null
export function hideCocoShortcuts(routes: AppRouteRecordRaw[], shortcuts: string[], parent?: string): AppRouteRecordRaw[]
