import { defineStore } from 'pinia'
import { reactive, ref } from 'vue'
import { ApiError, errorMessage } from '../services/api'
import { itemApi, type Filters, type ItemCard } from '../services/items'

export const useItemFeed = defineStore('item-feed', () => {
  const filters = ref<Filters>({ q: '', areaId: null })
  const items = ref<ItemCard[]>([])
  const nextCursor = ref<string | null>(null)
  const selectedId = ref<string | null>(null)
  const loading = ref(false)
  const loaded = ref(false)
  const error = ref('')
  const scroll = { items: 0, map: 0 }
  const pages = reactive({ items: 1, map: 1 })
  const presentation = reactive({
    view: 'wall' as 'list' | 'wall',
    status: 'all' as 'all' | 'open' | 'claimed',
  })
  let revision = 0

  function invalidate() {
    revision++
    loaded.value = false
    loading.value = false
    nextCursor.value = null
    items.value = []
    pages.items = 1
    pages.map = 1
  }

  async function load(next = false, limit?: number) {
    if (next && (loading.value || !nextCursor.value)) return
    const request = ++revision
    loading.value = true
    error.value = ''
    const cursor = next ? nextCursor.value : null
    try {
      const page = await itemApi.list({ ...filters.value }, cursor, limit)
      if (request !== revision) return
      if (next) {
        const existing = new Set(items.value.map(item => item.id))
        items.value = [...items.value, ...page.items.filter(item => !existing.has(item.id))]
      } else {
        items.value = page.items
      }
      nextCursor.value = page.nextCursor
      loaded.value = true
    } catch (failure) {
      if (request === revision) error.value = errorMessage(failure)
    } finally {
      if (request === revision) loading.value = false
    }
  }

  function search(query: Filters, limit?: number) {
    filters.value = { q: query.q.trim(), areaId: query.areaId }
    selectedId.value = null
    scroll.items = 0
    scroll.map = 0
    invalidate()
    return load(false, limit)
  }

  async function refreshSelection() {
    const id = selectedId.value
    const request = revision
    if (!id) return
    try {
      const updated = await itemApi.detail(id)
      if (selectedId.value !== id || revision !== request) return
      items.value = items.value.map(item => item.id === id ? updated : item)
    } catch (failure) {
      if (selectedId.value === id && revision === request && failure instanceof ApiError
          && (failure.status === 404 || failure.status === 410)) {
        selectedId.value = null
        await load()
      }
    }
  }

  return { filters, items, nextCursor, selectedId, loading, loaded, error, scroll, pages, presentation, invalidate, load,
    search, refreshSelection }
})
