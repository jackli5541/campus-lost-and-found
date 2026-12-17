import Matter from 'matter-js'
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { prefersReducedMotion } from './browsePresentation'

const { Bodies, Body, Composite, Constraint, Engine } = Matter
const limit = Math.PI / 60
const step = 1000 / 60
const arm = 72
const clamp = (value: number, max: number) => Math.max(-max, Math.min(max, value))

interface Tag {
  slot: HTMLElement
  swing: HTMLElement
  visible: boolean
  angle: number
  body?: Matter.Body
  hinge?: Matter.Constraint
  quiet: number
  deadline: number
}

interface Grip {
  id: string
  pointer: number
  x: number
  y: number
  lastX: number
  lastAt: number
  angle: number
  throwSpeed: number
  dragging: boolean
}

// The rotating DOM stays in normal layout. Each visible, moving tag has
// an independent pendulum centered on the pin drawn at the top of its slot.
export function useTagWallMotion() {
  const enabled = ref(false)
  const tags = new Map<string, Tag>()
  const slots = new Map<Element, Tag>()
  const preference = prefersReducedMotion()
  let observer: IntersectionObserver | undefined
  let engine: Matter.Engine | undefined
  let frame = 0
  let lastFrame = 0
  let accumulated = 0
  let lastScroll = 0
  let lastNudge = 0
  let grip: Grip | undefined
  let ignoreClick: { id: string; until: number } | undefined

  function paint(tag: Tag, angle: number) {
    tag.angle = angle
    if (angle === 0) tag.swing.style.removeProperty('--swing')
    else tag.swing.style.setProperty('--swing', angle + 'rad')
  }

  function detach(tag: Tag) {
    if (engine && tag.body && tag.hinge) Composite.remove(engine.world, [tag.hinge, tag.body])
    tag.body = undefined
    tag.hinge = undefined
  }

  function reset(tag: Tag) {
    detach(tag)
    paint(tag, 0)
    tag.quiet = 0
  }

  function setPose(body: Matter.Body, angle: number) {
    Body.setPosition(body, { x: -arm * Math.sin(angle), y: arm * Math.cos(angle) })
    Body.setAngle(body, angle)
  }

  function setMomentum(body: Matter.Body, velocity: number) {
    Body.setVelocity(body, {
      x: -arm * Math.cos(body.angle) * velocity,
      y: -arm * Math.sin(body.angle) * velocity,
    })
    Body.setAngularVelocity(body, velocity)
  }

  function wake(tag: Tag, impulse: number) {
    if (!engine || !tag.visible) return
    if (!tag.body) {
      const body = Bodies.rectangle(0, arm, 104, 96, {
        frictionAir: .056,
        collisionFilter: { mask: 0 },
      })
      setPose(body, tag.angle)
      const hinge = Constraint.create({
        pointA: { x: 0, y: 0 }, bodyB: body,
        // With the body already tilted, rotate the local attachment offset too.
        pointB: { x: arm * Math.sin(tag.angle), y: -arm * Math.cos(tag.angle) },
        length: 0, stiffness: .92, damping: .06,
      })
      tag.body = body
      tag.hinge = hinge
      Composite.add(engine.world, [body, hinge])
    }
    setMomentum(tag.body, clamp(Body.getAngularVelocity(tag.body) + impulse, .058))
    tag.quiet = 0
    tag.deadline = performance.now() + 2600
    if (!frame) frame = requestAnimationFrame(tick)
  }

  function stopFrame() {
    if (frame) cancelAnimationFrame(frame)
    frame = 0
    lastFrame = 0
    accumulated = 0
  }

  function tick(now: number) {
    frame = 0
    if (!engine) return
    accumulated += lastFrame ? Math.min(48, now - lastFrame) : step
    lastFrame = now
    while (accumulated + .01 >= step) {
      Engine.update(engine, step)
      accumulated -= step
      for (const tag of tags.values()) {
        if (!tag.body) continue
        const body = tag.body
        if (Math.abs(body.angle) > limit) {
          const velocity = Body.getAngularVelocity(body)
          const angle = clamp(body.angle, limit)
          setPose(body, angle)
          setMomentum(body, velocity * angle > 0 ? 0 : velocity)
        }
        const quiet = Math.abs(body.angle) < .011 && Math.abs(Body.getAngularVelocity(body)) < .004
        tag.quiet = quiet ? tag.quiet + 1 : 0
        if (tag.quiet >= 8 || now >= tag.deadline) reset(tag)
      }
    }
    for (const tag of tags.values()) {
      if (tag.body) paint(tag, clamp(tag.body.angle, limit))
    }
    if ([...tags.values()].some(tag => tag.body)) frame = requestAnimationFrame(tick)
    else stopFrame()
  }

  function bindSlot(id: string, slot: unknown) {
    const previous = tags.get(id)
    if (previous?.slot === slot) return
    if (previous) {
      observer?.unobserve(previous.slot)
      slots.delete(previous.slot)
      tags.delete(id)
      reset(previous)
      if (grip?.id === id) grip = undefined
    }
    if (!(slot instanceof HTMLElement)) return
    const swing = slot.querySelector<HTMLElement>('.tag-wall-swing')
    if (!swing) return
    const tag: Tag = { slot, swing, visible: false, angle: 0, quiet: 0, deadline: 0 }
    tags.set(id, tag)
    slots.set(slot, tag)
    observer?.observe(slot)
  }

  function onScroll() {
    const current = window.scrollY
    const change = current - lastScroll
    const now = performance.now()
    if (Math.abs(change) < 2 || now - lastNudge < 74) return
    lastScroll = current
    if (document.documentElement.classList.contains('item-view-transition')) return
    lastNudge = now
    const strength = Math.min(.036, .009 + Math.abs(change) * .0008)
    let column = 0
    for (const [id, tag] of tags) {
      const direction = column++ % 2 ? 1 : -1
      if (tag.visible && grip?.id !== id) wake(tag, strength * Math.sign(change) * direction)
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
    if (engine) {
      Composite.clear(engine.world, false, true)
      Engine.clear(engine)
      engine = undefined
    }
  }

  function configure() {
    if (preference.matches || typeof IntersectionObserver !== 'function') {
      disable()
      return
    }
    if (engine) return
    engine = Engine.create({ positionIterations: 4, velocityIterations: 3, constraintIterations: 4 })
    observer = new IntersectionObserver(entries => {
      for (const entry of entries) {
        const tag = slots.get(entry.target)
        if (!tag) continue
        tag.visible = entry.isIntersecting
        if (!tag.visible) {
          if (grip && tags.get(grip.id) === tag) grip = undefined
          reset(tag)
        }
      }
    }, { rootMargin: '-64px 0px -60px 0px' })
    for (const tag of tags.values()) observer.observe(tag.slot)
    lastScroll = window.scrollY
    window.addEventListener('scroll', onScroll, { passive: true })
    document.addEventListener('visibilitychange', onVisibilityChange)
    enabled.value = true
  }

  function pointerDown(id: string, event: PointerEvent) {
    if (!event.isPrimary || event.button !== 0 || grip) return
    const tag = tags.get(id)
    if (!tag) return
    ignoreClick = undefined
    grip = { id, pointer: event.pointerId, x: event.clientX, y: event.clientY, lastX: event.clientX,
      lastAt: event.timeStamp, angle: tag.angle, throwSpeed: 0, dragging: false }
  }

  function pointerMove(id: string, event: PointerEvent) {
    const press = grip
    const tag = tags.get(id)
    if (!press || press.id !== id || press.pointer !== event.pointerId || !tag) return
    const dx = event.clientX - press.x
    const dy = event.clientY - press.y
    if (!press.dragging) {
      if (Math.max(Math.abs(dx), Math.abs(dy)) < 8) return
      if (event.pointerType === 'touch' && Math.abs(dy) > Math.abs(dx)) {
        grip = undefined
        return
      }
      press.dragging = true
      detach(tag)
      const target = event.currentTarget
      if (target instanceof Element) {
        try { target.setPointerCapture(event.pointerId) } catch { /* A canceled pointer can no longer be captured. */ }
      }
    }
    if (event.cancelable) event.preventDefault()
    const delta = Math.max(8, event.timeStamp - press.lastAt)
    press.throwSpeed = clamp(-(event.clientX - press.lastX) / delta * step / 144, .048)
    press.lastX = event.clientX
    press.lastAt = event.timeStamp
    if (engine && tag.visible) paint(tag, clamp(press.angle - dx / 144, limit))
  }

  function pointerEnd(id: string, event: PointerEvent) {
    const press = grip
    if (!press || press.id !== id || press.pointer !== event.pointerId) return
    grip = undefined
    if (!press.dragging) return
    ignoreClick = { id, until: performance.now() + 450 }
    const tag = tags.get(id)
    if (tag) wake(tag, event.type === 'pointerup' && event.timeStamp - press.lastAt < 90 ? press.throwSpeed : 0)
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

