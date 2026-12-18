import { api, apiResponse, ApiError } from '../../services/api'
import { prepareImage } from '../../services/media'
import type { Area, ItemCard, ItemDetail, ItemInput, ItemPage } from '../../services/items'
import type { LostReport, MatchCandidate, ReportInput } from '../../services/matching'
import type { CursorPage } from '../../services/api'
import type { PublicNotice } from '../../services/notices'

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

export type AssistantSkill = 'auto' | 'describe' | 'route'
export interface ChatTurn { user: string; assistant: string }
export type BusinessResult =
  | { type: 'search'; data: ItemPage<ItemCard> }
  | { type: 'detail'; data: ItemDetail }
  | { type: 'report'; data: Partial<ReportInput> & { noticeTitle?: string; noticeDescription?: string; usePreviousPhoto?: boolean } }
  | { type: 'publish'; data: Partial<ItemInput> & { usePreviousPhoto?: boolean } }
  | { type: 'reports'; data: CursorPage<LostReport> }
  | { type: 'matches'; data: CursorPage<MatchCandidate> }
  | { type: 'claim'; data: { item: ItemDetail; candidateId: string } }
  | { type: 'notices'; data: CursorPage<PublicNotice> }
  | { type: 'notice'; data: { reportId: string; title: string; description: string } }
export type ChatToolResult = { type: 'description'; description: string } | { type: 'route'; draft: RouteDraft } | BusinessResult
export interface ChatReply { answer: string; results: ChatToolResult[] }
type ChatEvent = { type: 'queued' } | { type: 'delta'; text: string } | { type: 'tools'; names?: string[] }
  | { type: 'done'; reply: ChatReply } | { type: 'error'; status: number; code: string; message: string }

async function readChat(response: Response, onText: (text: string) => void, onTools: (names: string[]) => void, onQueued: () => void) {
  if (!response.body || !response.headers.get('Content-Type')?.startsWith('application/x-ndjson')) {
    throw new ApiError(0, 'INVALID_RESPONSE', '未收到助手的流式响应，请检查后端版本')
  }
  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  try {
    while (true) {
      const { done, value } = await reader.read()
      buffer += decoder.decode(value, { stream: !done })
      const lines = buffer.split('\n')
      buffer = lines.pop() ?? ''
      if (done && buffer.trim()) lines.push(buffer)
      for (const line of lines) {
        if (!line.trim()) continue
        const event: ChatEvent = JSON.parse(line)
        switch (event.type) {
          case 'queued': onQueued(); break
          case 'delta': onText(event.text); break
          case 'tools': onTools(event.names ?? []); break
          case 'done': return event.reply
          case 'error': throw new ApiError(event.status, event.code, event.message)
        }
      }
      if (done || buffer.length > 128 * 1024) break
    }
  } catch (error) {
    if (error instanceof ApiError) throw error
    throw new ApiError(0, 'STREAM_INTERRUPTED', '回复连接已中断，可以重试这条消息')
  } finally {
    await reader.cancel().catch(() => undefined)
    reader.releaseLock()
  }
  throw new ApiError(0, 'STREAM_INTERRUPTED', '回复连接已中断，可以重试这条消息')
}

function media(file: Blob, name: string) {
  const form = new FormData()
  form.set('file', file, name)
  form.set('consent', 'true')
  return form
}

export const assistantApi = {
  async chat(input: { history: ChatTurn[]; text: string; skill: AssistantSkill; page: string | null },
    file: File | undefined, csrf: string, signal: AbortSignal, onText: (text: string) => void, onTools: (names: string[]) => void, onQueued: () => void = () => {}) {
    const form = new FormData()
    form.set('turn', new Blob([JSON.stringify({ ...input, consent: true })], { type: 'application/json' }))
    if (file) form.set('file', await prepareImage(file, 'ITEM'))
    const response = await apiResponse('/assistant/chat/stream', 'POST', form, csrf,
      { Accept: 'application/x-ndjson, application/json' }, { signal, timeoutMs: 315_000 })
    return readChat(response, onText, onTools, onQueued)
  },
  async describe(file: File, csrf: string, signal: AbortSignal) {
    const image = await prepareImage(file, 'ITEM')
    return api<{ description: string }>('/assistant/descriptions', 'POST', media(image, image.name),
      csrf, undefined, { signal, timeoutMs: 35_000 })
  },
  transcribe(audio: Blob, csrf: string, signal: AbortSignal) {
    return api<{ transcript: string }>('/assistant/transcriptions', 'POST', media(audio, 'clip'),
      csrf, undefined, { signal, timeoutMs: 45_000 })
  },
  route(text: string, csrf: string, signal: AbortSignal) {
    return api<RouteDraft>('/assistant/routes', 'POST', { text, consent: true },
      csrf, undefined, { signal, timeoutMs: 35_000 })
  },
}
