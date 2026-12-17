import { defineStore } from 'pinia'
import { onBeforeUnmount, ref, shallowRef } from 'vue'
import type { RouteDraft } from './assistantApi'

export interface RouteFields {
  areaId: number | null
  start: string
  end: string
}

type ItemTarget = {
  kind: 'item'
  path: string
  selectedImage: () => File | undefined
  apply: (description: string) => boolean
}
type ReportTarget = { kind: 'report'; path: string; apply: (fields: RouteFields) => boolean }
type Target = ItemTarget | ReportTarget

export const useAssistantStore = defineStore('assistant', () => {
  const open = ref(false)
  const mode = ref<'auto' | 'describe' | 'route'>('auto')
  const form = shallowRef<Target>()
  const publicItem = shallowRef<{ id: string; title: string }>()
  return { open, mode, form, publicItem }
})

export function registerAssistantForm(target: Target) {
  const assistant = useAssistantStore()
  assistant.form = target
  onBeforeUnmount(() => {
    if (assistant.form === target) assistant.form = undefined
  })
}

export type AssistantResult = { type: 'description'; description: string } | { type: 'route'; draft: RouteDraft }
