import { formatTime } from '../../services/items'
import type { ReportStatus } from '../../services/matching'

export const reportStatusLabel: Record<ReportStatus, string> = {
  OPEN: '等待线索',
  VERIFYING: '核验中',
  FOUND: '已找回',
  CLOSED: '已关闭',
}

export function toCampusInput(value: string | null): string {
  if (!value) return ''
  const date = new Date(Date.parse(value) + 8 * 3_600_000)
  const iso = date.toISOString()
  return iso.endsWith(':00.000Z') ? iso.slice(0, 16) : iso.slice(0, -1)
}

export function parseCampusInput(value: string): number {
  return Date.parse(`${value}+08:00`)
}

export function formatLostPeriod(start: string | null, end: string | null, format = formatTime): string {
  if (start && end) return start === end ? format(start) : format(start) + ' 至 ' + format(end)
  if (start) return '起于 ' + format(start)
  if (end) return '截至 ' + format(end)
  return '遗失时间未知'
}