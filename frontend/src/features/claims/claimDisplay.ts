import type { ClaimAction, ClaimEvent, ClaimStatus } from '../../services/claims'

export const claimStatusLabels: Record<ClaimStatus, string> = {
  PENDING: '待核验',
  HANDOVER: '待交接',
  COMPLETED: '已完成',
  REJECTED: '已拒绝',
  WITHDRAWN: '已撤回',
  CLOSED: '已关闭',
}

export const claimActionLabels: Record<ClaimAction, string> = {
  SELECT: '选中交接',
  REJECT: '拒绝申请',
  WITHDRAW: '撤回申请',
  CANCEL_HANDOVER: '取消交接',
  COMPLETE: '确认已交接',
}

const closeReasons: Record<string, string> = {
  OTHER_CLAIM_COMPLETED: '拾获物已交接，申请已关闭',
  CLAIMED_OFFLINE: '拾获物已标记线下招领，申请已关闭',
  ITEM_REMOVED: '拾获物已下架，申请已关闭',
}

export function claimEventLabel(event: ClaimEvent) {
  if (event.action === 'APPLY') {
    return '提交申请'
  }
  if (event.action === 'CLOSE' && event.reasonCode) {
    return closeReasons[event.reasonCode] ?? '申请已关闭'
  }
  return claimActionLabels[event.action as ClaimAction] ?? claimStatusLabels[event.toStatus]
}
