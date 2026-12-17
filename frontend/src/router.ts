import type { Pinia } from 'pinia'
import { createRouter, createWebHistory } from 'vue-router'
import AuthPage from './pages/AuthPage.vue'
import ConversationPage from './pages/ConversationPage.vue'
import ConversationsPage from './pages/ConversationsPage.vue'
import MyCommentsPage from './pages/MyCommentsPage.vue'
import ItemFeedPage from './pages/ItemFeedPage.vue'
import CampusMapPage from './pages/CampusMapPage.vue'
import ItemDetailPage from './pages/ItemDetailPage.vue'
import ItemFormPage from './pages/ItemFormPage.vue'
import MyItemsPage from './pages/MyItemsPage.vue'
import ProfilePage from './pages/ProfilePage.vue'
import SectionPage from './pages/SectionPage.vue'
import ClaimApplyPage from './features/claims/ClaimApplyPage.vue'
import ClaimDetailPage from './features/claims/ClaimDetailPage.vue'
import ClaimListPage from './features/claims/ClaimListPage.vue'
import ItemMatchesPage from './features/matching/ItemMatchesPage.vue'
import LostReportDetailPage from './features/matching/LostReportDetailPage.vue'
import LostReportFormPage from './features/matching/LostReportFormPage.vue'
import LostReportsPage from './features/matching/LostReportsPage.vue'
import LostNoticeFeedPage from './features/matching/LostNoticeFeedPage.vue'
import LostNoticeDetailPage from './features/matching/LostNoticeDetailPage.vue'
import { installItemTransitions } from './features/item-browse/itemTransitions'
import { useItemFeed } from './stores/itemFeed'
import { useAssistantStore } from './features/assistant/assistantStore'
import { useAuthStore } from './stores/auth'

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
