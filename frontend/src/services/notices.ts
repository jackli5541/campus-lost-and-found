import { api, type CursorPage } from './api'
import type { Category } from './items'

export interface PublicNotice {
  id: string
  title: string
  description: string
  photoUrl?: string | null
  category: Category
  area: Category
  latitude?: number | null
  longitude?: number | null
  lostFromDate: string | null
  lostToDate: string | null
  publicTags: string[]
  publisher: { id: string; nickname: string }
  publishedAt: string
}

export interface OwnerNotice {
  id: string
  title: string
  description: string
  active: boolean
  visible: boolean
  publishedAt: string
  updatedAt: string
}

export interface NoticeManagement { notice: OwnerNotice | null }
export interface NoticeInput { title: string; description: string }
export interface NoticeFilters { q: string; categoryId: number | null; areaId: number | null }
const managerPath = (id: string) => '/me/reports/' + encodeURIComponent(id) + '/notice'

export const noticeApi = {
  list(filters: NoticeFilters, cursor?: string) {
    const query = new URLSearchParams()
    if (filters.q) query.set('q', filters.q)
    if (filters.categoryId !== null) query.set('categoryId', String(filters.categoryId))
    if (filters.areaId !== null) query.set('areaId', String(filters.areaId))
    if (cursor) query.set('cursor', cursor)
    return api<CursorPage<PublicNotice>>('/notices?' + query)
  },
  detail: (id: string) => api<PublicNotice>('/notices/' + encodeURIComponent(id)),
  manage: (reportId: string) => api<NoticeManagement>(managerPath(reportId)),
  publish: (reportId: string, input: NoticeInput, csrf: string) =>
    api<NoticeManagement>(managerPath(reportId), 'PUT', input, csrf),
  withdraw: (reportId: string, csrf: string) =>
    api<NoticeManagement>(managerPath(reportId), 'DELETE', undefined, csrf),
}

export function defaultNotice(category: string, area: string, tags: string[]): NoticeInput {
  const features = tags.join('、')
  return {
    title: [...('寻找' + features + '的' + category)].slice(0, 80).join(''),
    description: '在' + area + '附近遗失物品，特征为' + features + '。如有线索请站内留言，谢谢！',
  }
}

export function lostDate(start: string | null, end: string | null) {
  if (start && end && start !== end) return start + ' 至 ' + end
  if (start || end) return (start || end)!
  return '日期未确定'
}
