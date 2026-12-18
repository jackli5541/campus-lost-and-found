import { onBeforeUnmount, onMounted, ref } from 'vue'
import { prefersReducedMotion } from './browsePresentation'

const limit = 5 * Math.PI / 180
const viewportClearance = 6
const dragThreshold = 8
const dragResponse = .018
const damping = 3.8
const frequency = Math.sqrt(10 ** 2 - damping ** 2)
const stillAngle = .00035
const stillSpeed = .003
const clamp = (value: number, max: number) => Math.max(-max, Math.min(max, value))

interface Tag {
  slot: HTMLElement
  swing: HTMLElement
  visible: boolean
  leftLimit: number
  rightLimit: number
  displacement: number
  speed: number
}

interface Grip {
  id: string
  tag: Tag
  pointer: number
  x: number
  y: number
  lastX: number
  lastAt: number
  origin: number
  lever: number
  target: number
  throwSpeed: number
  dragging: boolean
}

function measureSwing(tag: Tag) {
  const { left, right, height } = tag.slot.getBoundingClientRect()
  const viewportWidth = document.documentElement.clientWidth
  const measureLimit = (room: number) => {
    const travel = Math.max(0, room - viewportClearance) / Math.max(1, height)
    return Math.asin(Math.min(Math.sin(limit), travel))
  }
  tag.leftLimit = measureLimit(left)
  tag.rightLimit = measureLimit(viewportWidth - right)
}

function paint(tag: Tag) {
  // A positive CSS rotation swings the bottom of the tag to the left.
  const availableAngle = tag.displacement > 0 ? tag.leftLimit : tag.rightLimit
  if (tag.displacement === 0 || availableAngle === 0) {
    tag.swing.style.removeProperty('transform')
    return
  }
  const angle = availableAngle * Math.tanh(tag.displacement / availableAngle)
  tag.swing.style.transform = `rotate(${angle}rad)`
}

function advanceSwing(tag: Tag, seconds: number) {
  // Sample the damped pendulum at the display's frame time.
  const sine = Math.sin(frequency * seconds)
  const cosine = Math.cos(frequency * seconds)
  const decay = Math.exp(-damping * seconds)
  const { displacement, speed } = tag
  const phase = (speed + damping * displacement) / frequency
  tag.displacement = decay * (displacement * cosine + phase * sine)
  tag.speed = decay * (speed * cosine - (damping * phase + frequency * displacement) * sine)
}

export function useTagWallMotion() {
  const enabled = ref(false)
  const tags = new Map<string, Tag>()
  const slots = new Map<Element, Tag>()
  const moving = new Set<Tag>()
  const preference = prefersReducedMotion()
  let observer: IntersectionObserver | undefined
  let frame = 0
  let lastFrame = 0
  let lastScroll = 0
  let lastNudge = 0
  let grip: Grip | undefined
  let foreground: Tag | undefined
  let ignoreClick: { id: string; until: number } | undefined

  function stopFrame() {
    if (frame) cancelAnimationFrame(frame)
    frame = 0
    lastFrame = 0
  }

  function rest(tag: Tag) {
    moving.delete(tag)
    delete tag.slot.dataset.moving
  }

  function reset(tag: Tag) {
    rest(tag)
    if (foreground === tag) {
      delete tag.slot.dataset.foreground
      foreground = undefined
    }
    tag.displacement = 0
    tag.speed = 0
    paint(tag)
  }

  function wake(tag: Tag) {
    if (!moving.has(tag)) {
      moving.add(tag)
      tag.slot.dataset.moving = ''
    }
    if (!frame) {
      lastFrame = performance.now()
      frame = requestAnimationFrame(tick)
    }
  }

  function tick(now: number) {
    const seconds = Math.max(0, Math.min(.05, (now - lastFrame) / 1000))
    lastFrame = Math.max(now, lastFrame)

    for (const tag of moving) {
      if (grip?.tag === tag && grip.dragging) {
        tag.displacement += (grip.target - tag.displacement) * -Math.expm1(-seconds / dragResponse)
        if (Math.abs(grip.target - tag.displacement) < stillAngle) {
          tag.displacement = grip.target
          rest(tag)
        }
        paint(tag)
        continue
      }

      advanceSwing(tag, seconds)
      if (Math.abs(tag.displacement) < stillAngle && Math.abs(tag.speed) < stillSpeed) reset(tag)
      else paint(tag)
    }

    if (moving.size) frame = requestAnimationFrame(tick)
    else {
      frame = 0
      lastFrame = 0
    }
  }

  function bindSlot(id: string, slot: unknown) {
    const previous = tags.get(id)
    if (previous?.slot === slot) return
    if (previous) {
      observer?.unobserve(previous.slot)
      slots.delete(previous.slot)
      tags.delete(id)
      reset(previous)
      if (grip?.tag === previous) grip = undefined
    }
    if (!(slot instanceof HTMLElement)) return
    const swing = slot.querySelector<HTMLElement>('.tag-wall-swing')
    if (!swing) return
    const tag: Tag = { slot, swing, visible: false, leftLimit: limit, rightLimit: limit, displacement: 0, speed: 0 }
    tags.set(id, tag)
    slots.set(slot, tag)
    observer?.observe(slot)
  }

  function onScroll() {
    const current = window.scrollY
    if (document.hidden || document.documentElement.classList.contains('item-view-transition')) {
      lastScroll = current
      return
    }
    const change = current - lastScroll
    const now = performance.now()
    if (Math.abs(change) < 2 || now - lastNudge < 74) return
    lastScroll = current
    lastNudge = now
    const strength = Math.min(.4, .09 + Math.abs(change) * .004)
    let column = 0
    for (const tag of tags.values()) {
      const direction = column++ % 2 ? 1 : -1
      if (!tag.visible || grip?.tag === tag) continue
      if (!moving.has(tag)) measureSwing(tag)
      tag.speed = clamp(tag.speed + strength * Math.sign(change) * direction, .75)
      wake(tag)
    }
  }

  function onVisibilityChange() {
    if (!document.hidden) {
      lastScroll = window.scrollY
      return
    }
    grip = undefined
    stopFrame()
    for (const tag of tags.values()) reset(tag)
  }

  function disable() {
    enabled.value = false
    observer?.disconnect()
    observer = undefined
    window.removeEventListener('scroll', onScroll)
    document.removeEventListener('visibilitychange', onVisibilityChange)
    grip = undefined
    ignoreClick = undefined
    stopFrame()
    for (const tag of tags.values()) {
      reset(tag)
      tag.visible = false
    }
  }

  function configure() {
    if (preference.matches || typeof IntersectionObserver !== 'function') {
      disable()
      return
    }
    if (observer) return
    observer = new IntersectionObserver(entries => {
      for (const entry of entries) {
        const tag = slots.get(entry.target)
        if (!tag) continue
        tag.visible = entry.isIntersecting
        if (!tag.visible) {
          if (grip?.tag === tag) grip = undefined
          reset(tag)
        }
      }
    }, { rootMargin: '-64px 0px -60px 0px' })
    for (const tag of tags.values()) observer.observe(tag.slot)
    lastScroll = window.scrollY
    lastNudge = 0
    window.addEventListener('scroll', onScroll, { passive: true })
    document.addEventListener('visibilitychange', onVisibilityChange)
    enabled.value = true
  }

  function pointerDown(id: string, event: PointerEvent) {
    if (!enabled.value || !event.isPrimary || event.button !== 0 || grip) return
    const tag = tags.get(id)
    if (!tag?.visible) return
    ignoreClick = undefined
    grip = {
      id, tag, pointer: event.pointerId, x: event.clientX, y: event.clientY,
      lastX: event.clientX, lastAt: event.timeStamp, origin: 0,
      lever: Math.max(90, event.clientY - tag.swing.getBoundingClientRect().top),
      target: 0, throwSpeed: 0, dragging: false,
    }
  }

  function pointerMove(id: string, event: PointerEvent) {
    const press = grip
    if (!press || press.id !== id || press.pointer !== event.pointerId) return
    const { tag } = press
    if (!press.dragging) {
      const dx = event.clientX - press.x
      const dy = event.clientY - press.y
      if (event.pointerType === 'touch' && Math.abs(dy) >= dragThreshold && Math.abs(dy) > Math.abs(dx)) {
        grip = undefined
        return
      }
      if (Math.abs(dx) < dragThreshold) return
      press.dragging = true
      measureSwing(tag)
      if (foreground) delete foreground.slot.dataset.foreground
      foreground = tag
      tag.slot.dataset.foreground = ''
      press.origin = tag.displacement
      press.x += Math.sign(dx) * dragThreshold
      tag.speed = 0
      const target = event.currentTarget
      if (target instanceof Element) {
        try { target.setPointerCapture(event.pointerId) } catch { /* The pointer may have been canceled. */ }
      }
    }

    if (event.cancelable) event.preventDefault()
    const elapsed = Math.max(.004, (event.timeStamp - press.lastAt) / 1000)
    const speed = clamp((press.lastX - event.clientX) / (elapsed * press.lever), 1.15)
    press.throwSpeed += (speed - press.throwSpeed) * -Math.expm1(-elapsed / .038)
    press.lastX = event.clientX
    press.lastAt = event.timeStamp
    const target = press.origin + (press.x - event.clientX) / press.lever
    press.target = Math.max(-tag.rightLimit * 2.5, Math.min(tag.leftLimit * 2.5, target))
    wake(tag)
  }

  function pointerEnd(id: string, event: PointerEvent) {
    const press = grip
    if (!press || press.id !== id || press.pointer !== event.pointerId) return
    grip = undefined
    if (!press.dragging) return
    ignoreClick = { id, until: performance.now() + 450 }
    const elapsed = Math.max(0, (event.timeStamp - press.lastAt) / 1000)
    press.tag.speed = event.type === 'pointerup' ? press.throwSpeed * Math.exp(-elapsed / .055) : 0
    wake(press.tag)
  }

  function pointerLeave(id: string, event: PointerEvent) {
    if (grip?.id === id && grip.pointer === event.pointerId && !grip.dragging) grip = undefined
  }

  function guardClick(id: string, event: Event) {
    if (!(event instanceof MouseEvent) || event.detail === 0 || ignoreClick?.id !== id || performance.now() > ignoreClick.until) return
    ignoreClick = undefined
    event.preventDefault()
    event.stopImmediatePropagation()
  }

  onMounted(() => {
    configure()
    preference.addEventListener('change', configure)
  })
  onBeforeUnmount(() => {
    preference.removeEventListener('change', configure)
    disable()
    tags.clear()
    slots.clear()
  })

  return { enabled, bindSlot, pointerDown, pointerMove, pointerEnd, pointerLeave, guardClick }
}
