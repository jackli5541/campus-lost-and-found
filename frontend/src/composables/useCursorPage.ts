import { ref, shallowRef } from 'vue'
import { errorMessage, type CursorPage } from '../services/api'

export function useCursorPage<T extends { id: string }>(
  fetchPage: (cursor?: string) => Promise<CursorPage<T>>,
) {
  const entries = shallowRef<T[]>([])
  const nextCursor = ref<string | null>(null)
  const loading = ref(false)
  const failure = ref('')

  async function load(cursor?: string) {
    if (loading.value) {
      return
    }
    loading.value = true
    failure.value = ''
    if (!cursor) {
      entries.value = []
      nextCursor.value = null
    }
    try {
      const result = await fetchPage(cursor)
      const knownIds = new Set(entries.value.map(entry => entry.id))
      entries.value = [...entries.value, ...result.items.filter(entry => !knownIds.has(entry.id))]
      nextCursor.value = result.nextCursor
    } catch (error) {
      failure.value = errorMessage(error)
    } finally {
      loading.value = false
    }
  }

  function loadMore() {
    if (nextCursor.value) {
      return load(nextCursor.value)
    }
  }

  function retry() {
    return nextCursor.value ? loadMore() : load()
  }

  return { entries, nextCursor, loading, failure, load, loadMore, retry }
}
