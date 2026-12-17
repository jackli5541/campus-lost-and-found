import { onMounted, onUnmounted, ref, shallowRef } from 'vue'
import { ApiError, errorMessage } from '../../services/api'
import { socialApi, type Message, type PublicPerson } from '../../services/social'
import { useAuthStore } from '../../stores/auth'
import { useMessageOutbox } from '../../stores/messageOutbox'

const POLL_INTERVAL = 5_000
const MAX_POLL_INTERVAL = 60_000

function compareMessageTime(first: Message, second: Message): number {
  const timestampDifference = Date.parse(first.createdAt) - Date.parse(second.createdAt)
  if (timestampDifference) {
    return timestampDifference
  }
  const firstFraction = (first.createdAt.match(/\.(\d+)/)?.[1] ?? '').padEnd(9, '0')
  const secondFraction = (second.createdAt.match(/\.(\d+)/)?.[1] ?? '').padEnd(9, '0')
  return firstFraction.localeCompare(secondFraction) || first.id.localeCompare(second.id)
}

export function useConversationMessages(conversationId: string) {
  const auth = useAuthStore()
  const outbox = useMessageOutbox()
  const messages = shallowRef<Message[]>([])
  const peer = shallowRef<PublicPerson>()
  const olderCursor = ref<string | null>(null)
  const loading = ref(false)
  const unavailable = ref(false)
  const loadError = ref('')
  const syncError = ref('')
  let latestCursor: string | null = null
  let timer: ReturnType<typeof setTimeout> | undefined
  let active = false
  let polling = false
  let pollInterval = POLL_INTERVAL

  function merge(received: Message[]) {
    if (!active || !received.length) {
      return
    }
    const merged = new Map(messages.value.map(message => [message.id, message]))
    for (const message of received) {
      merged.set(message.id, message)
      const pending = outbox.messages.get(conversationId)
      if (pending?.input.clientMsgId === message.clientMsgId && message.sender.id === auth.profile?.id) {
        outbox.messages.delete(conversationId)
      }
    }
    messages.value = [...merged.values()].sort(compareMessageTime)
  }

  function canPoll(): boolean {
    return active && !!peer.value && auth.status === 'user'
      && !unavailable.value && document.visibilityState === 'visible'
  }

  function schedulePoll(delay = pollInterval) {
    clearTimeout(timer)
    if (canPoll() && !polling) {
      timer = setTimeout(() => void poll(), delay)
    }
  }

  async function poll() {
    if (!canPoll() || polling) {
      return
    }
    polling = true
    try {
      let nextPage: string | null
      do {
        const after = latestCursor ?? undefined
        const page = await auth.withSession(() => socialApi.messages(conversationId, { after }))
        if (!active) {
          return
        }
        peer.value = page.peer
        if (!after) {
          olderCursor.value = page.nextCursor
        }
        merge(page.items)
        latestCursor = page.latestCursor
        nextPage = after ? page.nextCursor : null
      } while (nextPage && canPoll())
      syncError.value = ''
      pollInterval = POLL_INTERVAL
    } catch (error) {
      if (error instanceof ApiError && error.status === 404) {
        unavailable.value = true
        peer.value = undefined
        messages.value = []
        loadError.value = errorMessage(error)
        return
      }
      syncError.value = '留言同步失败，稍后自动重试'
      pollInterval = Math.min(pollInterval * 2, MAX_POLL_INTERVAL)
    } finally {
      polling = false
      schedulePoll()
    }
  }

  async function load(cursor?: string) {
    if (loading.value) {
      return
    }
    loading.value = true
    loadError.value = ''
    try {
      const page = await auth.withSession(() => socialApi.messages(conversationId, { cursor }))
      if (!active) {
        return
      }
      peer.value = page.peer
      olderCursor.value = page.nextCursor
      if (!cursor) {
        latestCursor = page.latestCursor
        schedulePoll()
      }
      merge(page.items)
    } catch (error) {
      unavailable.value = error instanceof ApiError && error.status === 404
      loadError.value = errorMessage(error)
    } finally {
      loading.value = false
    }
  }

  function loadOlder() {
    if (olderCursor.value) {
      return load(olderCursor.value)
    }
  }

  function refreshSoon() {
    schedulePoll(0)
  }

  onMounted(() => {
    active = true
    document.addEventListener('visibilitychange', refreshSoon)
    void load()
  })

  onUnmounted(() => {
    active = false
    clearTimeout(timer)
    document.removeEventListener('visibilitychange', refreshSoon)
  })

  return { messages, peer, olderCursor, loading, unavailable, loadError, syncError, load, loadOlder, merge, refreshSoon }
}
