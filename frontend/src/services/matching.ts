import { api, type CursorPage } from './api'
import type { Upload } from './items'

export type ReportStatus = 'OPEN' | 'VERIFYING' | 'FOUND' | 'CLOSED'
export type CandidateFilter = 'NEW' | 'READ' | 'IGNORED' | 'UNAVAILABLE'
export type FeedbackAction = 'MARK_READ' | 'IGNORE' | 'RESTORE'
export type CandidatePerspective = 'seeker' | 'finder'

interface Label {
  id: number
  label: string
}

export interface LostReport {
  id: string
  version: string
  status: ReportStatus
  category: Label
  area: Label
  latitude?: number | null
  longitude?: number | null
  lostStartAt: string | null
  lostEndAt: string | null
  publicTags: string[]
  updatedAt: string
}

export interface ReportDetail {
  report: LostReport
  privateProof: string | null
  photoUrl: string | null
}

export interface ReportInput {
  categoryId: number
  areaId: number
  latitude?: number | null
  longitude?: number | null
  lostStartAt: string | null
  lostEndAt: string | null
  publicTags: string[]
  privateProof: string | null
  photoMediaId?: string | null
}

interface ReportReceipt {
  id: string
  status: ReportStatus
  version: string
}

interface CandidateReason {
  ruleVersion: number
  categoryMatched: boolean
  areaMatched: boolean
  matchedTags: string[]
  foundTimeUnknown: boolean
}

interface Feedback {
  readAt: string | null
  ignoredAt: string | null
}

export interface MatchCandidate extends Feedback {
  id: string
  status: 'ACTIVE' | 'PAUSED' | 'INVALID'
  canApply: boolean
  score: number
  reason: CandidateReason | null
  unavailableReason: string | null
  item: {
    id: string
    name: string
    description: string
    coverUrl: string
    status: 'OPEN' | 'HANDOVER' | 'CLAIMED'
    areaLabel: string | null
    publishedAt: string
  } | null
  loss: {
    areaLabel: string | null
    lostFromDate: string | null
    lostToDate: string | null
    matchedTags: string[]
  } | null
}

const reportsPath = '/me/reports'

function reportPath(id: string): string {
  return `${reportsPath}/${encodeURIComponent(id)}`
}

function paginated(path: string, cursor?: string, filters?: URLSearchParams): string {
  const params = filters ?? new URLSearchParams()
  if (cursor) {
    params.set('cursor', cursor)
  }
  return params.size ? `${path}?${params}` : path
}

export const matchingApi = {
  uploadPhoto(file: File, csrf: string) {
    const form = new FormData()
    form.set('file', file)
    form.set('purpose', 'LOST_REPORT')
    return api<Upload>('/media', 'POST', form, csrf)
  },

  reports(cursor?: string) {
    return api<CursorPage<LostReport>>(paginated(reportsPath, cursor))
  },

  report(id: string) {
    return api<ReportDetail>(reportPath(id))
  },

  create(input: ReportInput, key: string, csrf: string) {
    return api<ReportReceipt>(reportsPath, 'POST', input, csrf, { 'Idempotency-Key': key })
  },

  update(id: string, version: string, input: Partial<ReportInput>, csrf: string) {
    return api<ReportReceipt>(reportPath(id), 'PATCH', { ...input, expectedVersion: version }, csrf)
  },

  close(id: string, version: string, key: string, csrf: string) {
    return api<ReportReceipt>(`${reportPath(id)}/close`, 'POST', { expectedVersion: version }, csrf,
      { 'Idempotency-Key': key })
  },

  candidates(perspective: CandidatePerspective, id: string, filter: CandidateFilter, cursor?: string) {
    const root = perspective === 'seeker' ? reportPath(id) : `/me/items/${encodeURIComponent(id)}`
    return api<CursorPage<MatchCandidate>>(paginated(`${root}/candidates`, cursor, new URLSearchParams({ filter })))
  },

  feedback(id: string, action: FeedbackAction, csrf: string) {
    return api<Feedback>(`/me/candidates/${encodeURIComponent(id)}/feedback`, 'PATCH', { action }, csrf)
  },
}
