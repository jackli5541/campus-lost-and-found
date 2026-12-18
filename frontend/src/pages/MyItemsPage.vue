<script setup lang="ts">
import PageBack from '../components/PageBack.vue'
import { onMounted, ref } from 'vue'
import ListLoading from '../components/ListLoading.vue'
import ItemTile from '../components/ItemTile.vue'
import { ApiError, errorMessage } from '../services/api'
import { itemApi, type Area, type Filters, type ManagedItem } from '../services/items'
import { useAuthStore } from '../stores/auth'
import { useItemFeed } from '../stores/itemFeed'

type Change = 'MARK_CLAIMED' | 'REOPEN' | 'REMOVE'
const actionLabel = { MARK_CLAIMED: '标记已认领', REOPEN: '重新开放', REMOVE: '下架' }
const actionCopy = {
  MARK_CLAIMED: '确认已在线下把物品交还给失主？该物品仍会公开显示。',
  REOPEN: '重新开放后，物品会显示为待认领。',
  REMOVE: '下架后，公开列表、详情和主图都将停止展示。',
}
const auth = useAuthStore()
const feed = useItemFeed()
const items = ref<ManagedItem[]>([])
const filters = ref<Filters>({ q: '', areaId: null })
const areas = ref<Area[]>([])
const keyword = ref('')
const areaId = ref<number | null>(null)
const nextCursor = ref<string | null>(null)
const loading = ref(false)
const loaded = ref(false)
const failure = ref('')
const result = ref('')
const dialog = ref(false)
const selected = ref<{ item: ManagedItem; action: Change }>()
const reason = ref('')
const actionError = ref('')
const submitting = ref(false)
const refreshRequired = ref(false)
let sequence = 0
let failedMore = false
let pending: { input: string; key: string } | undefined

async function load(more = false) {
  if (more && (loading.value || !nextCursor.value)) return
  const request = ++sequence
  failedMore = more
  loading.value = true
  failure.value = ''
  const cursor = more ? nextCursor.value : null
  try {
    const page = await auth.withSession(() => itemApi.mine(filters.value, cursor))
    if (request !== sequence) return
    if (more) {
      const seen = new Set(items.value.map(item => item.id))
      items.value = [...items.value, ...page.items.filter(item => !seen.has(item.id))]
    } else {
      items.value = page.items
    }
    nextCursor.value = page.nextCursor
    loaded.value = true
  } catch (error) {
    if (request === sequence) failure.value = errorMessage(error) + (!more && items.value.length ? '，当前仍显示上次结果。' : '')
  } finally {
    if (request === sequence) loading.value = false
  }
}

onMounted(async () => {
  void load()
  try {
    areas.value = await itemApi.areas()
  } catch {
    // Keyword search remains available when the campus catalog is unavailable.
  }
})

function search() {
  filters.value = { q: keyword.value.trim(), areaId: areaId.value }
  void load()
}

function open(item: ManagedItem, action: Change) {
  selected.value = { item, action }
  actionError.value = ''
  reason.value = ''
  refreshRequired.value = false
  dialog.value = true
}

function close() {
  if (!submitting.value) dialog.value = false
}

function checkResult() {
  close()
  void load()
}

async function change() {
  if (submitting.value || refreshRequired.value || !selected.value) return
  const { item, action } = selected.value
  const text = action === 'REOPEN' ? reason.value.trim() : undefined
  if (action === 'REOPEN' && (!text || [...text].length > 200)) {
    actionError.value = '请填写 1～200 个字符的重开理由'
    return
  }
  const input = JSON.stringify([item.id, item.version, action, text])
  if (pending?.input !== input) pending = { input, key: crypto.randomUUID() }
  const key = pending.key
  submitting.value = true
  result.value = ''
  actionError.value = ''
  try {
    if (action === 'REMOVE') {
      await auth.withSession(csrf => itemApi.remove(item.id, item.version, key, csrf))
    } else {
      await auth.withSession(csrf => itemApi.action(item.id, action, item.version, text, key, csrf))
    }
    pending = undefined
    result.value = actionLabel[action] + '成功'
    feed.invalidate()
    dialog.value = false
    await load()
  } catch (error) {
    actionError.value = errorMessage(error)
    if (error instanceof ApiError && (error.status === 0 || error.status >= 500)) {
      actionError.value = '操作结果暂无法确认。可重试同一操作，或刷新列表核对。'
    } else {
      pending = undefined
      refreshRequired.value = error instanceof ApiError && [404, 409, 410].includes(error.status)
    }
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <section class="managed-items">
    <PageBack fallback="/me" />
    <div class="managed-heading">
      <h1>我的发布</h1>
      <q-btn unelevated color="primary" icon="add" label="发布拾获物" to="/items/new" />
    </div>
    <q-form class="card social-panel glass-surface" role="search" @submit.prevent="search">
      <div class="styled-search">
        <q-input v-model="keyword" outlined dense type="search" maxlength="100" label="搜索我的发布">
          <template #prepend><q-icon name="search" /></template>
        </q-input>
        <q-btn unelevated color="primary" type="submit" label="搜索" />
      </div>
      <q-select outlined dense :model-value="areaId" aria-label="校园区域" :options="[{ id: null, label: '全部区域' }, ...areas]"
        option-value="id" option-label="label" emit-value map-options @update:model-value="areaId = $event; search()" />
    </q-form>
    <q-banner v-if="result" dense class="notice" role="status">{{ result }}</q-banner>
    <q-banner v-if="failure" dense class="error-banner" role="alert">
      {{ failure }}
      <template #action><q-btn flat color="negative" label="重试" @click="load(failedMore)" /></template>
    </q-banner>
    <div v-if="items.length" class="item-grid managed-grid refreshable-results" :aria-busy="loading" :inert="loading">
      <ItemTile v-for="item in items" :key="item.id" :item="item">
        <template #actions>
          <q-btn flat color="primary" class="glass-surface glass-surface--raised" :to="{ name: 'item-claims', params: { id: item.id } }" label="认领申请" />
          <q-btn flat color="primary" class="glass-surface glass-surface--raised" :to="{ name: 'item-candidates', params: { id: item.id } }" label="匹配线索" />
          <q-btn v-if="item.actions.includes('EDIT')" flat color="primary" class="glass-surface glass-surface--raised" icon="edit"
            :to="{ name: 'item-edit', params: { id: item.id } }" label="编辑" />
          <q-btn v-if="item.actions.includes('MARK_CLAIMED')" flat color="primary" class="glass-surface glass-surface--raised" label="标记已认领" @click="open(item, 'MARK_CLAIMED')" />
          <q-btn v-if="item.actions.includes('REOPEN')" flat color="primary" class="glass-surface glass-surface--raised" label="重新开放" @click="open(item, 'REOPEN')" />
          <q-btn v-if="item.actions.includes('REMOVE')" flat color="negative" class="glass-surface glass-surface--raised" icon="remove_circle" label="下架" @click="open(item, 'REMOVE')" />
        </template>
      </ItemTile>
    </div>
    <ListLoading v-if="loading && !loaded" label="正在加载我的发布" />
    <q-card v-else-if="!failure && !items.length" flat bordered class="state-card glass-surface refreshable-results" :aria-busy="loading">
      <q-icon name="inventory_2" size="28px" color="primary" /><p>没有符合条件的发布记录。</p>
    </q-card>
    <q-btn v-else-if="nextCursor && !failure" outline color="primary" class="list-more" label="加载更多" :disable="loading" @click="load(true)" />

    <q-dialog v-model="dialog" :persistent="submitting" aria-labelledby="item-dialog-title">
      <q-card v-if="selected" class="confirm-card glass-surface glass-surface--raised">
        <q-form @submit.prevent="change">
          <q-card-section class="item-dialog-fields">
            <h2 id="item-dialog-title">{{ actionLabel[selected.action] }} · {{ selected.item.name }}</h2>
            <p>{{ actionCopy[selected.action] }}</p>
            <q-input v-if="selected.action === 'REOPEN'" v-model="reason" outlined type="textarea" rows="3"
              maxlength="200" label="重开理由" :disabled="submitting" required />
            <q-banner v-if="actionError" dense class="error-banner" role="alert">{{ actionError }}</q-banner>
          </q-card-section>
          <q-card-actions align="right">
            <q-btn flat color="secondary" label="取消" :disabled="submitting" @click="close" />
            <q-btn v-if="actionError" flat color="primary" label="刷新列表" :disabled="submitting" @click="checkResult" />
            <q-btn v-if="!refreshRequired" unelevated :color="selected.action === 'REMOVE' ? 'negative' : 'primary'"
              type="submit" :disabled="submitting" :label="submitting ? '提交中…' : '确认' + actionLabel[selected.action]" />
          </q-card-actions>
        </q-form>
      </q-card>
    </q-dialog>
  </section>
</template>
