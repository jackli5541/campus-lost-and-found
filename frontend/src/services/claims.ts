import { api, ApiError, type CursorPage } from './api'
import type { ItemStatus } from './items'

export type ClaimStatus = 'PENDING' | 'HANDOVER' | 'COMPLETED' | 'REJECTED' | 'WITHDRAWN' | 'CLOSED'
export type ClaimAction = 'SELECT' | 'REJECT' | 'WITHDRAW' | 'CANCEL_HANDOVER' | 'COMPLETE'

interface ClaimState {
  id: string
  status: ClaimStatus
  version: string
}

interface ClaimItemState {
  id: string
  status: ItemStatus
  version: string
  isClaimed: boolean
}

export interface ClaimSummary {
  claim: ClaimState
  item: ClaimItemState
  itemName: string | null
  itemRemoved: boolean
  updatedAt: string
  allowedActions: ClaimAction[]
}

export interface ClaimEvent {
  action: string
  fromStatus: ClaimStatus | null
  toStatus: ClaimStatus
  reasonCode: string | null
  createdAt: string
}

export interface ClaimDetail {
  summary: ClaimSummary
  proof: string
  rejectionReason: string | null
  reportId: string | null
  contactUserId: string | null
  publisher: boolean
  timeline: ClaimEvent[]
}

export interface ClaimApplication {
  expectedItemVersion: string
  proof: string
  candidateId?: string
}

export interface ClaimActionInput {
  type: ClaimAction
  expectedVersion: string
  expectedItemVersion: string
  reason?: string
}

interface ClaimReceipt {
  claim: ClaimState
  item: ClaimItemState
}

function itemClaims(id: string) {
  return '/items/' + encodeURIComponent(id) + '/claims'
}

function detailPath(id: string) {
  return '/me/claims/' + encodeURIComponent(id)
}

export function claimResultUncertain(error: unknown) {
  return error instanceof ApiError && (error.status === 0 || error.status >= 500)
}

export const claimApi = {
  apply: (id: string, input: ClaimApplication, key: string, csrf: string) =>
    api<ClaimReceipt>(itemClaims(id), 'POST', input, csrf, { 'Idempotency-Key': key }),

  list(item?: string, cursor?: string) {
    const path = item ? '/me' + itemClaims(item) : '/me/claims'
    const query = cursor ? '?' + new URLSearchParams({ cursor }) : ''
    return api<CursorPage<ClaimSummary>>(path + query)
  },

  detail: (id: string) => api<ClaimDetail>(detailPath(id)),

  action: (id: string, input: ClaimActionInput, key: string, csrf: string) =>
    api<ClaimReceipt>(detailPath(id) + '/actions', 'POST', input, csrf, { 'Idempotency-Key': key }),
}
