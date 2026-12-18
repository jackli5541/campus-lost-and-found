import { api } from './api'

export interface Category { id: number; label: string }
export interface Area extends Category { latitude: number; longitude: number }
export type ItemStatus = 'OPEN' | 'HANDOVER' | 'CLAIMED'
export type ItemAction = 'EDIT' | 'MARK_CLAIMED' | 'REOPEN' | 'REMOVE'
export interface ItemCard {
  id: string
  name: string
  description: string
  publicDescription: string
  coverUrl: string
  publishedAt: string
  publisher: { id: string; nickname: string; avatarUrl: string | null }
  status: ItemStatus
  isClaimed: boolean
  area: Area | null
  latitude?: number | null
  longitude?: number | null
  categoryId?: number | null
}
export interface ItemDetail extends ItemCard {
  version: string
  pickupPlace: string
  contactLabel: string
  category: Category | null
  publicTags: string[]
  foundStartAt: string | null
  foundEndAt: string | null
}
export interface ManagedItem extends ItemCard { version: string; actions: ItemAction[] }
export interface ItemEditor extends ItemDetail { coverMediaId: string; actions: ItemAction[] }
export interface ItemInput {
  name: string
  description: string
  pickupPlace: string
  contactLabel: string
  coverMediaId: string
  categoryId: number | null
  areaId: number | null
  latitude?: number | null
  longitude?: number | null
  publicTags: string[]
  foundStartAt: string | null
  foundEndAt: string | null
}
export interface Upload { assetId: string; expiresAt: string; previewUrl: string }
export interface ItemPage<T> { items: T[]; nextCursor: string | null }
export interface Filters { q: string; areaId: number | null; status?: ItemStatus }
interface Receipt { id: string; version: string; status: ItemStatus; detailHref: string }

function query(filters: Filters, cursor?: string | null, limit?: number) {
  const parameters = new URLSearchParams()
  if (filters.q) parameters.set('q', filters.q)
  if (filters.status) parameters.set('status', filters.status)
  if (filters.areaId !== null) parameters.set('areaId', String(filters.areaId))
  if (cursor) parameters.set('cursor', cursor)
  if (limit !== undefined) parameters.set('limit', String(limit))
  return parameters.size ? '?' + parameters.toString() : ''
}

// Share catalog requests across the map, feeds and forms. Failed requests are not cached.
function cachedCatalog<T extends object>(path: string) {
  let value: T[] | undefined
  let expires = 0
  let pending: Promise<T[]> | undefined
  return async (): Promise<T[]> => {
    if (!value || Date.now() >= expires) {
      if (!pending) {
        pending = api<T[]>(path).then(result => {
          value = result
          expires = Date.now() + 60_000
          return result
        }).finally(() => { pending = undefined })
      }
      const loaded = await pending
      return loaded.map(entry => ({ ...entry }))
    }
    return value.map(entry => ({ ...entry }))
  }
}

export const itemApi = {
  list: (filters: Filters, cursor?: string | null, limit?: number, signal?: AbortSignal) =>
    api<ItemPage<ItemCard>>('/items' + query(filters, cursor, limit), 'GET', undefined, undefined, undefined, { signal }),
  mine: (filters: Filters, cursor?: string | null) => api<ItemPage<ManagedItem>>('/me/items' + query(filters, cursor)),
  detail: (id: string) => api<ItemDetail>('/items/' + encodeURIComponent(id)),
  editor: (id: string) => api<ItemEditor>('/me/items/' + encodeURIComponent(id)),
  categories: cachedCatalog<Category>('/catalog/categories'),
  areas: cachedCatalog<Area>('/catalog/areas'),
  upload(file: File, csrf: string) {
    const form = new FormData()
    form.set('file', file)
    form.set('purpose', 'ITEM')
    return api<Upload>('/media', 'POST', form, csrf)
  },
  publish: (input: ItemInput, key: string, csrf: string) =>
    api<Receipt>('/items', 'POST', input, csrf, { 'Idempotency-Key': key }),
  edit: (id: string, input: Partial<ItemInput>, expectedVersion: string, csrf: string) =>
    api<ItemEditor>('/items/' + encodeURIComponent(id), 'PATCH', { ...input, expectedVersion }, csrf),
  action: (id: string, type: 'MARK_CLAIMED' | 'REOPEN', expectedVersion: string, reason: string | undefined,
      key: string, csrf: string) => api<Receipt>('/items/' + encodeURIComponent(id) + '/actions', 'POST',
    { type, expectedVersion, reason }, csrf, { 'Idempotency-Key': key }),
  remove: (id: string, expectedVersion: string, key: string, csrf: string) =>
    api<void>('/items/' + encodeURIComponent(id), 'DELETE', undefined, csrf,
      { 'Idempotency-Key': key, 'If-Match': '"' + expectedVersion + '"' }),
}

const displayTime = new Intl.DateTimeFormat('zh-CN', {
  dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Shanghai',
})
export const formatTime = (value: string) => displayTime.format(new Date(value))
