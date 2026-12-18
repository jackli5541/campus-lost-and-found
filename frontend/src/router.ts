import type { Pinia } from 'pinia'
import { createRouter, createWebHistory } from 'vue-router'
import ItemFeedPage from './pages/ItemFeedPage.vue'
import { installItemTransitions } from './features/item-browse/itemTransitions'
import { useItemFeed } from './stores/itemFeed'
import { useAssistantStore } from './features/assistant/assistantStore'
import { useAuthStore } from './stores/auth'

const AuthPage = () => import('./pages/AuthPage.vue')
const ConversationPage = () => import('./pages/ConversationPage.vue')
const ConversationsPage = () => import('./pages/ConversationsPage.vue')
const MyCommentsPage = () => import('./pages/MyCommentsPage.vue')
const CampusMapPage = () => import('./pages/CampusMapPage.vue')
const ItemDetailPage = () => import('./pages/ItemDetailPage.vue')
const ItemFormPage = () => import('./pages/ItemFormPage.vue')
const MyItemsPage = () => import('./pages/MyItemsPage.vue')
const ProfilePage = () => import('./pages/ProfilePage.vue')
const SectionPage = () => import('./pages/SectionPage.vue')
const ClaimApplyPage = () => import('./features/claims/ClaimApplyPage.vue')
const ClaimDetailPage = () => import('./features/claims/ClaimDetailPage.vue')
const ClaimListPage = () => import('./features/claims/ClaimListPage.vue')
const ItemMatchesPage = () => import('./features/matching/ItemMatchesPage.vue')
const LostReportDetailPage = () => import('./features/matching/LostReportDetailPage.vue')
const LostReportFormPage = () => import('./features/matching/LostReportFormPage.vue')
const LostReportsPage = () => import('./features/matching/LostReportsPage.vue')
const LostNoticeFeedPage = () => import('./features/matching/LostNoticeFeedPage.vue')
const LostNoticeDetailPage = () => import('./features/matching/LostNoticeDetailPage.vue')

export function makeRouter(pinia: Pinia) {
  const feed = useItemFeed(pinia)
  const router = createRouter({
    history: createWebHistory(),
    scrollBehavior: to => ({
      top: to.name === 'items' ? feed.scroll.items : 0,
      behavior: 'instant',
    }),
    routes: [
      { path: '/', redirect: '/items' },
      { path: '/items', name: 'items', component: ItemFeedPage },
      { path: '/map', name: 'map', component: CampusMapPage },
      { path: '/notices', name: 'notices', component: LostNoticeFeedPage },
      { path: '/notices/:id', name: 'notice-detail', component: LostNoticeDetailPage, props: true },
      { path: '/items/:id', name: 'item-detail', component: ItemDetailPage, props: true },
      {
        path: '/items/:id/claim',
        name: 'claim-apply',
        component: ClaimApplyPage,
        props: true,
        meta: { private: true },
      },
      { path: '/items/new', name: 'item-new', component: ItemFormPage, meta: { private: true } },
      { path: '/items/:id/edit', name: 'item-edit', component: ItemFormPage, props: true, meta: { private: true } },
      { path: '/login', name: 'login', component: AuthPage, props: { mode: 'login' }, meta: { guests: true } },
      { path: '/register', name: 'register', component: AuthPage, props: { mode: 'register' }, meta: { guests: true } },
      { path: '/me', name: 'profile', component: ProfilePage, meta: { private: true } },
      { path: '/me/items', name: 'my-items', component: MyItemsPage, meta: { private: true } },
      { path: '/me/comments', name: 'my-comments', component: MyCommentsPage, meta: { private: true } },
      { path: '/me/conversations', name: 'conversations', component: ConversationsPage, meta: { private: true } },
      {
        path: '/me/conversations/:id',
        name: 'conversation',
        component: ConversationPage,
        props: true,
        meta: { private: true },
      },
      { path: '/me/reports', name: 'my-reports', component: LostReportsPage, meta: { private: true } },
      { path: '/me/reports/new', name: 'report-new', component: LostReportFormPage, meta: { private: true } },
      {
        path: '/me/reports/:id',
        name: 'report-detail',
        component: LostReportDetailPage,
        props: true,
        meta: { private: true },
      },
      {
        path: '/me/reports/:id/edit',
        name: 'report-edit',
        component: LostReportFormPage,
        props: true,
        meta: { private: true },
      },
      {
        path: '/me/items/:id/candidates',
        name: 'item-candidates',
        component: ItemMatchesPage,
        props: true,
        meta: { private: true },
      },
      {
        path: '/me/claims',
        name: 'my-claims',
        component: ClaimListPage,
        meta: { private: true },
      },
      {
        path: '/me/claims/:id',
        name: 'claim-detail',
        component: ClaimDetailPage,
        props: true,
        meta: { private: true },
      },
      {
        path: '/me/items/:id/claims',
        name: 'item-claims',
        component: ClaimListPage,
        props: true,
        meta: { private: true },
      },
      {
        path: '/:pathMatch(.*)*',
        component: SectionPage,
        props: { title: '页面未找到', icon: 'wrong_location', description: '请返回失物招领首页。' },
      },
    ],
  })

  router.beforeEach(async (to) => {
    const auth = useAuthStore(pinia)
    if (!to.meta.private && !to.meta.guests) return
    if (auth.status === 'unknown') await auth.restore()
    if (to.meta.private && auth.status === 'guest') {
      return { name: 'login', query: { next: to.fullPath } }
    }
    if (to.meta.guests && auth.status === 'user') return { name: 'items' }
  })
  const assistant = useAssistantStore(pinia)
  installItemTransitions(router, feed, () => assistant.open)
  return router
}
