import { defineStore } from 'pinia'
import { reactive, ref, shallowRef } from 'vue'
import { ApiError, errorMessage } from '../services/api'
import { itemApi, type Filters, type ItemCard, type ItemPage } from '../services/items'

const CACHE_PAGES = 5
const CACHE_TTL = 60_000

export const useItemFeed = defineStore('item-feed', () => {
  const filters = ref<Filters>({ q: '', areaId: null })
  const items = shallowRef<ItemCard[]>([])
  const nextCursor = ref<string | null>(null)
  const selectedId = ref<string | null>(null)
  const loading = ref(false)
  const loaded = ref(false)
  const hasSnapshot = ref(false)
  const error = ref('')
  const scroll = { items: 0, map: 0 }
  const pages = reactive({ items: 1, map: 1 })
  const presentation = reactive({
    view: 'wall' as 'list' | 'wall',
    status: 'all' as 'all' | 'open' | 'claimed',
  })
  const lastPage = ref<number | null>(null)
  const currentPage = ref(1)
  const cursors = new Map<number, string | null>([[1, null]])
  const cache = new Map<number, { data: ItemPage<ItemCard>; at: number }>()
  let pageSize = 0
  let revision = 0
  let active: AbortController | undefined
  let failedPage = 1

  function invalidate(preserveSnapshot = false) {
    revision++
    active?.abort()
    active = undefined
    cache.clear()
    cursors.clear()
    cursors.set(1, null)
    pageSize = 0
    loaded.value = false
    loading.value = false
    error.value = ''
    failedPage = 1
    if (!preserveSnapshot) {
      currentPage.value = 1
      lastPage.value = null
      nextCursor.value = null
      items.value = []
      hasSnapshot.value = false
      pages.items = 1
      pages.map = 1
    }
  }

  function apply(page: number, data: ItemPage<ItemCard>) {
    items.value = data.items
    nextCursor.value = data.nextCursor
    currentPage.value = page
    pages.items = page
    pages.map = page
    loaded.value = true
    hasSnapshot.value = true
    if (data.nextCursor) cursors.set(page + 1, data.nextCursor)
    else lastPage.value = page
  }

  async function loadPage(page: number, limit: number, force = false) {
    if (pageSize !== 0 && pageSize !== limit) { invalidate(true); page = 1 }
    pageSize = limit
    if (!cursors.has(page)) return
    const request = ++revision
    active?.abort()
    active = undefined
    error.value = ''
    failedPage = page
    const existing = cache.get(page)
    if (!force && existing && Date.now() - existing.at < CACHE_TTL) {
      cache.delete(page)
      cache.set(page, existing)
      loading.value = false
      apply(page, existing.data)
      return
    }
    loading.value = true
    const controller = new AbortController()
    active = controller
    try {
      const cursor = cursors.get(page) ?? null
      const result = await itemApi.list({ ...filters.value }, cursor, limit, controller.signal)
      if (request !== revision) return
      if (page > 1 && result.items.length === 0) {
        for (const key of cursors.keys()) if (key >= page) cursors.delete(key)
        for (const key of cache.keys()) if (key >= page) cache.delete(key)
        await loadPage(page - 1, limit, true)
        return
      }
      // If the page boundary changed, subsequent cached pages and their cursors are obsolete.
      const oldNext = cursors.get(page + 1)
      if (!loaded.value || oldNext !== (result.nextCursor ?? undefined)) {
        for (const key of cursors.keys()) if (key > page) cursors.delete(key)
        for (const key of cache.keys()) if (key > page) cache.delete(key)
        lastPage.value = null
      }
      cache.delete(page)
      cache.set(page, { data: result, at: Date.now() })
      while (cache.size > CACHE_PAGES) cache.delete(cache.keys().next().value!)
      apply(page, result)
    } catch (failure) {
      if (request === revision && !controller.signal.aborted) error.value = errorMessage(failure)
    } finally {
      if (request === revision) { loading.value = false; active = undefined }
    }
  }

  function search(query: Filters, limit: number) {
    filters.value = { q: query.q.trim(), areaId: query.areaId, status: query.status }
    selectedId.value = null
    scroll.items = 0
    scroll.map = 0
    invalidate(true)
    return loadPage(1, limit)
  }

  function retry(limit: number) { return loadPage(failedPage, limit, true) }

  async function resume(limit: number) {
    const existing = cache.get(currentPage.value)
    if (!loaded.value || pageSize !== limit || !existing || Date.now() - existing.at >= CACHE_TTL) {
      await loadPage(loaded.value ? currentPage.value : 1, limit, true)
    } else {
      await refreshSelection()
    }
  }

  async function refreshSelection() {
    const id = selectedId.value
    const request = revision
    if (!id) return
    try {
      const updated = await itemApi.detail(id)
      if (selectedId.value !== id || revision !== request) return
      if (filters.value.q || (filters.value.status && updated.status !== filters.value.status)
          || (filters.value.areaId !== null && updated.area?.id !== filters.value.areaId)) {
        await loadPage(currentPage.value, pageSize || 6, true)
        return
      }
      for (const cached of cache.values()) {
        cached.data = { ...cached.data, items: cached.data.items.map(item => item.id === id ? updated : item) }
      }
      items.value = items.value.map(item => item.id === id ? updated : item)
    } catch (failure) {
      if (selectedId.value === id && revision === request && failure instanceof ApiError
          && (failure.status === 404 || failure.status === 410)) {
        selectedId.value = null
        await loadPage(currentPage.value, pageSize || 6, true)
      }
    }
  }

  return { filters, items, nextCursor, selectedId, loading, loaded, hasSnapshot, error, scroll, pages, presentation,
    currentPage, lastPage, invalidate, loadPage, search, retry, resume, refreshSelection }
})
