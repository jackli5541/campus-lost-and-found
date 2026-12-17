import { defineStore } from 'pinia'
import { reactive, watch } from 'vue'
import type { MessageInput } from '../services/social'
import { useAuthStore } from './auth'

export interface PendingMessage {
  input: MessageInput
  previewUrl: string | null
  state: 'sending' | 'uncertain'
}

export const useMessageOutbox = defineStore('message-outbox', () => {
  const auth = useAuthStore()
  const messages = reactive(new Map<string, PendingMessage>())

  watch(
    () => auth.profile?.id,
    () => messages.clear(),
    { flush: 'sync' },
  )

  return { messages }
})
