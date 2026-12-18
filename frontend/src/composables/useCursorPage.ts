import { ref, shallowRef } from 'vue'
import { errorMessage, type CursorPage } from '../services/api'

export function useCursorPage<T extends { id: string }>(
  fetchPage: (cursor?: string) => Promise<CursorPage<T>>,
) {
  const entries = shallowRef<T[]>([])
  const nextCursor = ref<string | null>(null)
  const loading = ref(false)
  const loaded = ref(false)
  const failure = ref('')
  let requestId = 0
  let failedCursor: string | undefined

  async function load(cursor?: string) {
    if (cursor && loading.value) {
      return
    }
    const request = ++requestId
    loading.value = true
    failure.value = ''
    failedCursor = cursor
    try {
      const result = await fetchPage(cursor)
      if (request !== requestId) return
      const previous = cursor ? entries.value : []
      const knownIds = new Set(previous.map(entry => entry.id))
      entries.value = [...previous, ...result.items.filter(entry => !knownIds.has(entry.id))]
      nextCursor.value = result.nextCursor
      loaded.value = true
    } catch (error) {
      if (request !== requestId) return
      failure.value = errorMessage(error) + (!cursor && entries.value.length ? '，当前仍显示上次结果。' : '')
    } finally {
      if (request === requestId) loading.value = false
    }
  }

  function loadMore() {
    if (nextCursor.value && !loading.value && !failure.value) {
      return load(nextCursor.value)
    }
  }

  function retry() {
    return load(failedCursor)
  }

  return { entries, nextCursor, loading, loaded, failure, load, loadMore, retry }
}
