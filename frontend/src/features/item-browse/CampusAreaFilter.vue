<script setup lang="ts">
import { computed, ref } from 'vue'
import type { Area } from '../../services/items'

const props = defineProps<{
  compact?: boolean
  areas: Area[]
  modelValue: number | null
}>()
const emit = defineEmits<{ 'update:modelValue': [value: number | null] }>()

const sections = [
  { key: 'north', label: '北校区' },
  { key: 'south', label: '南校区' },
  { key: 'public', label: '公共区域' },
] as const
type Scope = 'all' | typeof sections[number]['key']

const open = ref(false)
const scope = ref<Scope>('all')
const keyword = ref<string | null>('')
const current = computed(() => props.areas.find(area => area.id === props.modelValue))
const currentLabel = computed(() => current.value?.label ?? '全部地点')

function groupKey(label: string): Exclude<Scope, 'all'> {
  if (label.startsWith('北校区')) return 'north'
  if (label.startsWith('南校区')) return 'south'
  return 'public'
}

function searchText(value: string) {
  return value.normalize('NFKC').toLowerCase()
    .replace(/([南北])区/g, '$1校区')
    .replace(/(\d+)号(?:教学楼|楼)?/g, '$1')
    .replace(/[\s·()_-]+/g, '')
}

const results = computed(() => {
  const terms = (keyword.value ?? '').trim().split(/\s+/).map(searchText).filter(Boolean)
  const areas = props.areas.filter(area => {
    if (scope.value !== 'all' && groupKey(area.label) !== scope.value) return false
    const label = searchText(area.label)
    return terms.every(term => label.includes(term))
  })
  return sections.map(section => ({
    ...section,
    areas: areas.filter(area => groupKey(area.label) === section.key),
  })).filter(section => section.areas.length)
})

function show() {
  keyword.value = ''
  scope.value = 'all'
  open.value = true
}

function select(id: number | null) {
  open.value = false
  if (props.modelValue !== id) emit('update:modelValue', id)
}
</script>

<template>
  <div class="campus-area-filter">
    <q-btn outline no-caps color="primary" icon="place" :icon-right="compact ? undefined : 'expand_more'" class="area-trigger" :class="{ 'area-trigger--active': modelValue !== null }"
      :label="compact ? ($q.screen.width < 360 ? undefined : modelValue === null ? '地点' : '已筛选') : currentLabel" :title="currentLabel" :aria-label="'筛选地点，当前：' + currentLabel" aria-haspopup="dialog"
      @click="show" />
    <q-btn v-if="modelValue !== null && !compact" flat round color="primary" icon="close" class="area-clear"
      aria-label="清除地点筛选" @click="select(null)" />
  </div>

  <q-dialog v-model="open" :position="$q.screen.lt.sm ? 'bottom' : 'standard'" aria-labelledby="campus-area-heading">
    <q-card class="area-picker glass-surface glass-surface--raised">
      <header class="area-picker-header">
        <h2 id="campus-area-heading">选择地点</h2>
        <q-btn flat round dense icon="close" aria-label="关闭地点筛选" @click="open = false" />
      </header>
      <q-input v-model="keyword" outlined dense clearable type="search" maxlength="60" class="area-picker-search"
        placeholder="搜索楼名或楼号，如 11A" aria-label="搜索地点">
        <template #prepend><q-icon name="search" color="primary" /></template>
      </q-input>
      <div class="area-picker-scopes" role="group" aria-label="地点分组">
        <q-btn v-for="section in [{ key: 'all' as const, label: '全部' }, ...sections]" :key="section.key"
          dense :ripple="false" :unelevated="scope === section.key" :outline="scope !== section.key"
          :color="scope === section.key ? 'accent' : 'primary'"
          :text-color="scope === section.key ? 'accent-ink' : undefined"
          :label="section.label" :aria-pressed="scope === section.key" @click="scope = section.key" />
      </div>
      <div class="area-picker-results" aria-label="地点搜索结果">
        <div v-for="section in results" :key="section.key" class="area-picker-section">
          <h3>{{ section.label }}</h3>
          <button v-for="area in section.areas" :key="area.id" type="button" class="area-picker-option"
            :aria-label="area.label" :aria-pressed="area.id === modelValue" @click="select(area.id)">
            <span>{{ section.key === 'public' ? area.label : area.label.slice(section.label.length) }}</span>
            <q-icon v-if="area.id === modelValue" name="check" size="20px" aria-hidden="true" />
          </button>
        </div>
        <p v-if="!results.length" class="area-picker-empty" role="status">
          {{ areas.length ? '没有符合条件的地点。' : '暂无可选地点。' }}
        </p>
      </div>
      <footer v-if="modelValue !== null" class="area-picker-footer">
        <q-btn flat color="primary" label="查看全部地点" @click="select(null)" />
      </footer>
    </q-card>
  </q-dialog>
</template>

<style scoped>
.campus-area-filter { display: flex; flex: 1 1 140px; min-width: 0; align-items: center; gap: 2px; }
.area-trigger--active { background: #d6e8ff; }
.area-trigger { min-height: 40px; min-width: 0; flex: 1; }
.area-trigger :deep(.q-btn__content) { flex-wrap: nowrap; justify-content: space-between; text-align: left; }
.area-trigger :deep(.block) { flex: 1; overflow-wrap: anywhere; }
.area-clear { min-width: 40px; min-height: 40px; }
.area-picker { display: flex; flex-direction: column; width: min(100%, 470px); height: min(650px, 78dvh); }
.area-picker-header { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px 10px; }
.area-picker-header h2 { font-size: 19px; line-height: 1.3; margin: 0; }
.area-picker-search { margin: 0 16px; }
.area-picker-scopes { display: flex; flex-wrap: wrap; gap: 7px; padding: 12px 16px; border-bottom: 1px solid var(--border); }
.area-picker-scopes .q-btn { min-height: 36px; padding-inline: 9px; }
.area-picker-results { flex: 1; min-height: 0; overflow-y: auto; overscroll-behavior: contain; padding: 0 16px 12px; }
.area-picker-section h3 { font-size: 13px; color: var(--muted); margin: 13px 0 4px; line-height: 1.4; }
.area-picker-option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
  min-height: 44px;
  padding: 8px 10px;
  border: 0;
  border-radius: var(--radius-small);
  background: transparent;
  color: inherit;
  cursor: pointer;
  font: inherit;
  text-align: left;
}
.area-picker-option:hover, .area-picker-option[aria-pressed="true"] { background: var(--accent); color: var(--on-accent); }
.area-picker-option:focus-visible { outline: 2px solid var(--primary); outline-offset: -2px; }
.area-picker-empty { margin: 18px 0; color: var(--muted); }
.area-picker-footer { display: flex; justify-content: flex-end; padding: 6px 12px; border-top: 1px solid var(--border); }
@media (max-width: 354px) { .campus-area-filter { flex-basis: 100%; } }
</style>
