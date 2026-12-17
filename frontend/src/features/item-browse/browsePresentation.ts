import { computed } from 'vue'
import { useItemFeed } from '../../stores/itemFeed'

export function useBrowsePresentation(feed: ReturnType<typeof useItemFeed>) {
  const browse = feed.presentation
  const shown = computed(() => {
    return browse.status === 'all' ? feed.items
      : feed.items.filter(item => item.status === (browse.status === 'open' ? 'OPEN' : 'CLAIMED'))
  })
  return { browse, shown }
}

export function prefersReducedMotion() {
  return window.matchMedia('(prefers-reduced-motion: reduce)')
}

