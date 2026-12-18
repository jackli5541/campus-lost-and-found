import { computed } from 'vue'
import { useItemFeed } from '../../stores/itemFeed'

export function useBrowsePresentation(feed: ReturnType<typeof useItemFeed>) {
  const browse = feed.presentation
  const shown = computed(() => feed.items)
  return { browse, shown }
}

export function prefersReducedMotion() {
  return window.matchMedia('(prefers-reduced-motion: reduce)')
}

