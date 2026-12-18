import request from '@/config/axios'

export interface Prices {
  retailFen: number | null
  storeFen: number | null
  wholesaleFen: number | null
}
export interface CatalogIssue {
  skuId: number | null
  code: string
  message: string
}
export interface CatalogSku {
  id: number
  erpSkuCode: string
  barcode: string | null
  values: Record<string, string>
  availableBoxes: number | null
  active: boolean
  published: boolean
  prices: Prices
  issues: CatalogIssue[]
}
export interface CatalogProduct {
  id: number
  version: number
  displayName: string
  description: string
  image: string
  category: string
  categoryId: number | null
  sort: number
  sourceCode: string
  status: 'DRAFT' | 'ON_SALE' | 'PARTIAL' | 'OFF_SALE'
  syncedAt: string | null
  registration: {
    required: boolean
    number: string
    documentUrl: string
    validUntil: string | null
  }
  dimensions: { key: string; name: string; unit: string }[]
  skus: CatalogSku[]
  issues: CatalogIssue[]
}
const prefix = '/product/cocoflash'
export const page = (params: Record<string, unknown>) =>
  request.get<{ list: CatalogProduct[]; total: number }>({ url: `${prefix}/page`, params })
export const detail = (id: number) =>
  request.get<CatalogProduct>({ url: `${prefix}/detail`, params: { id } })
export const sync = () =>
  request.post<{ products: number; skus: number; issues: number }>({
    url: `${prefix}/sync`
  })
export const presentation = (data: unknown) =>
  request.put<CatalogProduct>({ url: `${prefix}/presentation`, data })
export const publication = (data: unknown) =>
  request.put<CatalogProduct>({ url: `${prefix}/publication`, data })

export type MaterialKind = 'IMAGE' | 'REGISTRATION'
export interface Material {
  id: string
  url: string
  kind: MaterialKind
  mediaType: string
}
export interface HistoryEntry {
  id: number
  productId: number
  actorId: number
  action: string
  previousVersion: number
  newVersion: number
  before: Record<string, unknown>
  after: Record<string, unknown>
  createdAt: string
}
export interface SyncRun {
  id: number
  startedAt: string
  completedAt: string | null
  state: string
  reason: string
  affected: string[]
  products: number | null
  skus: number | null
  issues: number | null
}
export interface SyncStatus {
  source: string
  scope: string
  lastAttempt: SyncRun | null
  lastSuccess: SyncRun | null
}
export const syncStatus = () => request.get<SyncStatus>({ url: `${prefix}/sync-status` })
export const history = (id: number) => request.get<HistoryEntry[]>({ url: `${prefix}/history`, params: { id } })
export const uploadMaterial = (productId: number, version: number, kind: MaterialKind, file: File) => {
  const data = new FormData()
  data.append('productId', String(productId))
  data.append('version', String(version))
  data.append('kind', kind)
  data.append('file', file)
  return request.post<Material>({ url: `${prefix}/material`, data, headersType: 'multipart/form-data' })
}
export const material = (id: string, productId: number, kind: MaterialKind) =>
  request.download<Blob>({ url: `${prefix}/material/${id}`, params: { productId, kind } })

export interface BuyerPreviewSku {
  id: number
  availableBoxes: number | null
  priceFen: number | null
  buyable: boolean
  reason: string | null
}
export const buyerPreview = (role: 'RETAIL' | 'STORE' | 'WHOLESALE') =>
  request.get<{ id: number; skus: BuyerPreviewSku[] }[]>({ url: `${prefix}/buyer-preview`, params: { role } })

export interface CatalogCategory {
  id: number
  name: string
  sort: number
  version: number
  filters: string[]
  availableFilters: { key: string; name: string; unit: string }[]
}
export const categories = () => request.get<CatalogCategory[]>({ url: `${prefix}/categories` })
export const createCategory = (name: string) => request.post<CatalogCategory>({ url: `${prefix}/categories`, data: { name } })
export const updateCategory = (data: Pick<CatalogCategory, 'id' | 'name' | 'sort' | 'version' | 'filters'>) =>
  request.put<CatalogCategory>({ url: `${prefix}/categories`, data })

export interface DisplayDimension {
  key: string
  name: string
  unit: string
  values: string[]
}
export interface DisplayAssignment {
  skuId: number
  values: Record<string, string>
}
export interface DisplayGroupEdit {
  id: number
  version: number
  products: { id: number; version: number }[]
  dimensions: DisplayDimension[]
  assignments: DisplayAssignment[]
}
export interface DisplayGroup {
  id: number
  version: number
  products: CatalogProduct[]
  dimensions: DisplayDimension[]
  assignments: DisplayAssignment[]
}
export const historyPage = (id: number, pageNo: number, pageSize: number, anchor?: string) =>
  request.get<{ total: number; anchor: string; list: HistoryEntry[] }>({
    url: `${prefix}/history-page`, params: { id, pageNo, pageSize, anchor }
  })
export const displayGroup = (id: number) =>
  request.get<DisplayGroup>({ url: `${prefix}/display-group`, params: { id } })
export const saveDisplayGroup = (data: DisplayGroupEdit) =>
  request.put<DisplayGroup>({ url: `${prefix}/display-group`, data })
