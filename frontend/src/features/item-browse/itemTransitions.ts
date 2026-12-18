import { nextTick, shallowRef } from 'vue'
import type { RouteLocationNormalized, Router } from 'vue-router'
import type { useItemFeed } from '../../stores/itemFeed'
import { prefersReducedMotion, useBrowsePresentation } from './browsePresentation'

const transitioningId = shallowRef<string>()

export function sharedItemStyle(id: string, part: 'photo' | 'title') {
  if (transitioningId.value !== id) return undefined
  // Code points separated by hyphens give a CSS identifier with no escaping collisions.
  const key = Array.from(id, character => character.codePointAt(0)!.toString(16)).join('-')
  return { viewTransitionName: 'item-' + part + '-' + key }
}

function visibleSource(id: string) {
  return Array.from(document.querySelectorAll<HTMLElement>('[data-shared-photo]')).some(element => {
    if (element.dataset.sharedPhoto !== id) return false
    const rect = element.getBoundingClientRect()
    return rect.bottom > 0 && rect.top < window.innerHeight && rect.width > 0 && rect.height > 0
  })
}

interface Run {
  to: RouteLocationNormalized
  releaseGuard: () => void
  releaseUpdate: () => void
  transition?: ViewTransition
  timer?: number
}

export function installItemTransitions(router: Router, feed: ReturnType<typeof useItemFeed>, isAssistantOpen: () => boolean) {
  if (typeof document.startViewTransition !== 'function') return
  const motion = prefersReducedMotion()
  const { shown } = useBrowsePresentation(feed)
  let active: Run | undefined

  function finish(run: Run, skip = false) {
    if (active !== run) return
    active = undefined
    clearTimeout(run.timer)
    if (skip) run.transition?.skipTransition()
    run.releaseGuard()
    run.releaseUpdate()
    transitioningId.value = undefined
    document.documentElement.classList.remove('item-view-transition')
  }

  router.beforeEach(() => {
    if (active) finish(active, true)
  })

  router.beforeResolve(async (to, from) => {
    if (!from.matched.length || to.path === from.path || isAssistantOpen() || motion.matches || document.visibilityState === 'hidden') return
    const entering = from.name === 'items' && to.name === 'item-detail'
    const leaving = from.name === 'item-detail' && to.name === 'items'
    const id = entering ? to.params.id : leaving ? from.params.id : undefined
    const sharedId = typeof id === 'string' && shown.value.some(item => item.id === id) && visibleSource(id) ? id : undefined
    // Ordinary routes animate the live DOM so glass keeps sampling the canvas.
    if (!sharedId) return

    let releaseGuard!: () => void
    let releaseUpdate!: () => void
    const guard = new Promise<void>(resolve => { releaseGuard = resolve })
    const updated = new Promise<void>(resolve => { releaseUpdate = resolve })
    const run: Run = { to, releaseGuard, releaseUpdate }
    active = run
    transitioningId.value = sharedId
    document.documentElement.classList.add('item-view-transition')
    await nextTick()
    if (active !== run) return

    try {
      run.transition = document.startViewTransition(async () => {
        // Let Vue Router commit only after the browser has captured the old DOM.
        releaseGuard()
        await updated
        await nextTick()
        // Router scrollBehavior runs in its own nextTick after the route commits.
        await Promise.resolve()
      })
      run.timer = window.setTimeout(() => finish(run, true), 1200)
      void run.transition.ready.catch(() => finish(run, true))
      void run.transition.finished.then(() => finish(run), () => finish(run, true))
    } catch {
      finish(run, true)
    }

    return guard
  })

  router.afterEach((to, _from, failure) => {
    if (active?.to !== to) return
    if (failure) finish(active, true)
    else active.releaseUpdate()
  })
  router.onError(() => { if (active) finish(active, true) })
  motion.addEventListener('change', () => { if (motion.matches && active) finish(active, true) })
}

