import { api } from '../../services/api'
import type { Area } from '../../services/items'

export interface RouteDraft {
  timeline: {
    phase: 'LAST_POSSESSED' | 'PASSED' | 'FIRST_MISSING'
    placeText: string
    evidence: string
    area: Area | null
    occurredAt: string | null
  }[]
  window: { start: string; end: string } | null
  question: string | null
}

function media(file: Blob, name: string) {
  const form = new FormData()
  form.set('file', file, name)
  form.set('consent', 'true')
  return form
}

export const assistantApi = {
  describe(file: File, csrf: string, signal: AbortSignal) {
    return api<{ description: string }>('/assistant/descriptions', 'POST', media(file, file.name),
      csrf, undefined, { signal, timeoutMs: 15_000 })
  },
  transcribe(audio: Blob, csrf: string, signal: AbortSignal) {
    return api<{ transcript: string }>('/assistant/transcriptions', 'POST', media(audio, 'clip'),
      csrf, undefined, { signal, timeoutMs: 25_000 })
  },
  route(text: string, csrf: string, signal: AbortSignal) {
    return api<RouteDraft>('/assistant/routes', 'POST', { text, consent: true },
      csrf, undefined, { signal, timeoutMs: 15_000 })
  },
}
