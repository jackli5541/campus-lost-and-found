<script setup lang="ts">
import CampusPointPicker from '../features/item-browse/CampusPointPicker.vue'
import PageBack from '../components/PageBack.vue'
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { registerAssistantForm } from '../features/assistant/assistantStore'
import ListLoading from '../components/ListLoading.vue'
import ItemPhoto from '../components/ItemPhoto.vue'
import { ApiError, errorMessage } from '../services/api'
import { itemApi, type Area, type Category, type ItemEditor, type ItemInput, type Upload } from '../services/items'
import { useAuthStore } from '../stores/auth'
import { useItemFeed } from '../stores/itemFeed'

const props = defineProps<{ id?: string }>()
const router = useRouter()
const route = useRoute()
const auth = useAuthStore()
const feed = useItemFeed()
const editing = !!props.id
const blank = {
  name: '', description: '', pickupPlace: '', contactLabel: '请站内联系发布者',
  categoryId: null as number | null, areaId: null as number | null, latitude: null as number | null, longitude: null as number | null, tags: '', start: '', end: '',
}
type Fields = typeof blank
type Pending = { key: string; input: ItemInput; since: number }
type Draft = { fields: Fields; version?: string; needsImage?: boolean; pending?: Pending; savedAt?: number }
const draftMaxAge = 7 * 24 * 60 * 60 * 1000
const draftStatus = ref('')
const draftKey = 'campus-item-draft:' + auth.profile?.id + ':' + (props.id ?? 'new')
const fields = reactive<Fields>({ ...blank })
const original = ref<Fields>()
const item = ref<ItemEditor>()
const upload = ref<Upload>()
const pending = ref<Pending>()
const chosen = ref<File>()
const coverInput = ref<HTMLInputElement>()
const localImage = ref('')
const needsImage = ref(false)
const categories = ref<Category[]>([])
const areas = ref<Area[]>([])
const ready = ref(false)
const loading = ref(true)
const phase = ref<'editing' | 'uploading' | 'sending'>('editing')
const failure = ref('')
const startupError = ref('')
const conflict = ref(false)
const busy = computed(() => phase.value !== 'editing')
const preview = computed(() => localImage.value || upload.value?.previewUrl || pending.value &&
    '/api/v1/media/' + pending.value.input.coverMediaId + '/content' || item.value?.coverUrl)
const uploadLabel = computed(() => phase.value === 'uploading' ? '正在上传图片…'
  : phase.value === 'sending' ? '正在保存…' : pending.value ? '重试同一笔发布' : editing ? '保存修改' : '确认发布')
let active = true

registerAssistantForm({
  kind: 'item', path: route.path, selectedImage: () => chosen.value,
  apply(description) {
    if (!ready.value || busy.value || pending.value || conflict.value) return false
    if (fields.description.trim() && fields.description !== description
        && !window.confirm('用这段草稿替换表单中原有的物品描述？')) return false
    fields.description = description
    return true
  },
})

function readDraft(): Draft | undefined {
  try {
    const value = localStorage.getItem(draftKey) ?? sessionStorage.getItem(draftKey)
    if (!value) return
    const draft: Draft = JSON.parse(value)
    if (draft.savedAt && Date.now() - draft.savedAt > draftMaxAge && !draft.pending) {
      clearDraft()
      return
    }
    return draft
  } catch {
    return undefined
  }
}

function saveDraft() {
  if (!ready.value || !active) return
  try {
    localStorage.setItem(draftKey, JSON.stringify({
      fields: { ...fields }, version: item.value?.version,
      needsImage: needsImage.value || !!chosen.value || !!upload.value, pending: pending.value, savedAt: Date.now(),
    } satisfies Draft))
    sessionStorage.removeItem(draftKey)
    draftStatus.value = '草稿已保存在此设备'
  } catch {
    draftStatus.value = '此设备暂时无法保存草稿'
  }
}

function clearDraft() {
  try {
    localStorage.removeItem(draftKey)
    sessionStorage.removeItem(draftKey)
  } catch {
    // Storage is optional.
  }
}

function toCampusTime(value: string | null) {
  return value ? new Date(Date.parse(value) + 8 * 3_600_000).toISOString().slice(0, 16) : ''
}

function fromCampusTime(value: string) {
  return value ? new Date(value + '+08:00').toISOString() : null
}

async function load(restore = true) {
  ready.value = false
  loading.value = true
  startupError.value = ''
  conflict.value = false
  try {
    const [categoryList, areaList, current] = await Promise.all([
      itemApi.categories(), itemApi.areas(),
      props.id ? auth.withSession(() => itemApi.editor(props.id!)) : undefined,
    ])
    categories.value = categoryList
    areas.value = areaList
    item.value = current
    if (current?.category && !categoryList.some(category => category.id === current.category?.id)) {
      categories.value.push(current.category)
    }
    if (current?.area && !areaList.some(area => area.id === current.area?.id)) {
      areas.value.push(current.area)
    }
    if (current) {
      const values: Fields = {
        name: current.name, description: current.description, pickupPlace: current.pickupPlace,
        contactLabel: current.contactLabel, categoryId: current.category?.id ?? null,
        areaId: current.area?.id ?? null, latitude: current.latitude ?? null, longitude: current.longitude ?? null, tags: current.publicTags.join('、'),
        start: toCampusTime(current.foundStartAt), end: toCampusTime(current.foundEndAt),
      }
      original.value = values
      Object.assign(fields, values)
    }
    const draft = restore ? readDraft() : undefined
    if (draft && draft.version === current?.version) {
      Object.assign(fields, draft.fields)
      draftStatus.value = '已恢复此设备上的草稿'
      pending.value = draft.pending
      needsImage.value = !!draft.needsImage && !draft.pending
    } else if (draft && current) {
      failure.value = '服务器已有更新，已载入最新内容。'
    }
    ready.value = true
  } catch (error) {
    startupError.value = errorMessage(error)
  } finally {
    loading.value = false
  }
}

onMounted(() => load())
onBeforeUnmount(() => {
  active = false
  if (localImage.value) URL.revokeObjectURL(localImage.value)
})
watch([fields, pending, needsImage], saveDraft, { deep: true, flush: 'sync' })

function chooseImage(event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file) return
  if (file.size > 5 * 1024 * 1024) {
    failure.value = '图片大小不能超过 5 MB'
    return
  }
  if (localImage.value) URL.revokeObjectURL(localImage.value)
  failure.value = ''
  chosen.value = file
  upload.value = undefined
  localImage.value = URL.createObjectURL(file)
  needsImage.value = true
}

function formInput() {
  const text = (value: string, label: string, min: number, max: number) => {
    const cleaned = value.trim()
    const length = [...cleaned].length
    if (length < min || length > max) throw new Error(label + '须为 ' + min + '～' + max + ' 个字符')
    return cleaned
  }
  const tags = fields.tags.split(/[、,，]/).flatMap(value => value.trim() ? [text(value, '标签', 1, 20)] : [])
  if (tags.length > 5) throw new Error('最多填写 5 个公开标签')
  const start = fromCampusTime(fields.start)
  const end = fromCampusTime(fields.end)
  if (!!start !== !!end || start && end && (start > end || Date.parse(end) > Date.now())) {
    throw new Error('请填写成对的拾获时间，且结束时间不能晚于现在')
  }
  if (fields.latitude == null || fields.longitude == null) throw new Error('请在地图上标记拾获位置')
  return {
    name: text(fields.name, '名称', 2, 40),
    description: text(fields.description, '描述', 5, 500),
    pickupPlace: text(fields.pickupPlace, '领取地点', 1, 100),
    contactLabel: text(fields.contactLabel, '联系说明', 1, 40),
    categoryId: fields.categoryId,
    areaId: fields.areaId,
    latitude: fields.latitude, longitude: fields.longitude,
    publicTags: tags,
    foundStartAt: start,
    foundEndAt: end,
  }
}

function editChanges(input: ItemInput, previous: ItemEditor, old: Fields): Partial<ItemInput> {
  return Object.fromEntries(Object.entries(input).filter(([field, value]) => {
    switch (field) {
      case 'foundStartAt': return fields.start !== old.start
      case 'foundEndAt': return fields.end !== old.end
      case 'publicTags': return fields.tags !== old.tags
      case 'categoryId': return value !== old.categoryId
      case 'areaId': return value !== old.areaId
      default: return value !== previous[field as keyof ItemEditor]
    }
  }))
}

function abandonPending() {
  if (!window.confirm('请先到「我的发布」核对结果。确认放弃这笔重试记录？')) return
  pending.value = undefined
  upload.value = undefined
  needsImage.value = true
  failure.value = ''
}

async function submit() {
  if (busy.value || conflict.value || !ready.value) return
  failure.value = ''
  let attempt: Pending | undefined
  try {
    attempt = pending.value
    if (attempt && Date.now() - attempt.since >= draftMaxAge) {
      failure.value = '此提交已超过可重试期限。请到「我的发布」核对后再决定是否重新发布。'
      return
    }
    if (!attempt) {
      let input: Omit<ItemInput, 'coverMediaId'>
      try {
        input = formInput()
      } catch (error) {
        failure.value = error instanceof Error ? error.message : '请检查表单'
        return
      }
      if (chosen.value && (!upload.value || Date.parse(upload.value.expiresAt) <= Date.now())) {
        phase.value = 'uploading'
        const file = chosen.value
        upload.value = await auth.withSession(csrf => itemApi.upload(file, csrf))
      }
      const coverMediaId = upload.value?.assetId ?? (!needsImage.value ? item.value?.coverMediaId : undefined)
      if (!coverMediaId) {
        failure.value = '请选择拾获物主图'
        return
      }
      const payload = { ...input, coverMediaId }
      if (item.value && original.value) {
        const current = item.value
        const changes = editChanges(payload, current, original.value)
        if (!Object.keys(changes).length) {
          failure.value = '没有需要保存的修改'
          return
        }
        phase.value = 'sending'
        await auth.withSession(csrf => itemApi.edit(current.id, changes, current.version, csrf))
        if (active) await finish(current.id)
        return
      }
      attempt = { key: crypto.randomUUID(), input: payload, since: Date.now() }
      pending.value = attempt
    }
    phase.value = 'sending'
    const currentAttempt = attempt
    const receipt = await auth.withSession(csrf => itemApi.publish(currentAttempt.input, currentAttempt.key, csrf))
    if (active) await finish(receipt.id)
  } catch (error) {
    if (!active) return
    if (phase.value === 'sending' && error instanceof ApiError && (error.status === 0 || error.status >= 500)) {
      if (attempt) {
        pending.value = attempt
        failure.value = '发布结果暂无法确认。可重试同一笔发布，或前往「我的发布」核对。'
      } else {
        conflict.value = true
        failure.value = '保存结果暂无法确认，请重新读取已保存的物品信息。'
      }
    } else {
      const canStillRetry = error instanceof ApiError && (error.status === 401 || error.status === 403 ||
        ['IDEMPOTENCY_EXPIRED', 'IDEMPOTENCY_MISMATCH'].includes(error.code))
      if (!canStillRetry) {
        pending.value = undefined
      }
      failure.value = errorMessage(error)
      if (error instanceof ApiError && error.code === 'VERSION_CONFLICT') conflict.value = true
      if (error instanceof ApiError && error.code === 'MEDIA_UNAVAILABLE') {
        upload.value = undefined
        needsImage.value = true
      }
    }
  } finally {
    phase.value = 'editing'
  }
}

async function finish(id: string) {
  ready.value = false
  clearDraft()
  feed.invalidate()
  await router.replace({ name: 'item-detail', params: { id } })
}
</script>

<template>
  <section class="item-form-shell">
    <PageBack :fallback="editing ? { name: 'item-detail', params: { id: route.params.id } } : '/items'" />
    <div>
      <h1>{{ editing ? '编辑拾获物' : '发布拾获物' }}</h1>
      <p class="page-copy">填写物品特征与领取信息，方便失主核对。</p>
    </div>
    <ListLoading v-if="loading" label="正在加载表单" />
    <q-card v-else-if="startupError" flat bordered class="state-card glass-surface">
      <p role="alert">{{ startupError }}</p>
      <q-btn outline color="primary" label="重试" @click="load()" />
    </q-card>
    <q-form v-else class="card item-form glass-surface" @submit.prevent="submit">
      <q-banner v-if="failure" dense class="error-banner" role="alert">{{ failure }}</q-banner>
      <p v-if="draftStatus && !pending" class="muted" role="status">{{ draftStatus }}</p>
      <q-banner v-if="pending && !busy" dense class="notice" role="status">有一笔发布待核对，重试会沿用原提交标识。</q-banner>
      <q-banner v-if="needsImage && !chosen && !pending" dense class="notice" role="status">草稿文字已恢复，请重新选择图片。</q-banner>
      <fieldset :disabled="busy || !!pending || conflict">
        <div>
          <input ref="coverInput" hidden type="file" accept="image/jpeg,image/png,image/webp" @change="chooseImage" />
          <q-btn flat no-caps class="upload-zone" type="button" :disabled="busy || !!pending || conflict"
            :aria-label="preview ? '更换物品主图' : '上传物品主图'" @click="coverInput?.click()">
            <div v-if="preview" class="upload-preview"><ItemPhoto :src="preview" alt="拾获物主图预览" eager /></div>
            <span class="upload-prompt">
              <q-icon :name="preview ? 'photo_camera' : 'add_photo_alternate'" :size="preview ? '21px' : '32px'" />
              {{ preview ? '更换主图' : '上传物品主图' }}
              <small>JPEG、PNG 或 WebP，最大 5 MB</small>
            </span>
          </q-btn>
        </div>
        <q-input v-model="fields.name" outlined label="物品名称" placeholder="如黑色折叠伞" />
        <q-input v-model="fields.description" outlined type="textarea" rows="4" label="物品描述" placeholder="描述外观和公开特征" />
        <div>
          <q-select v-model="fields.categoryId" outlined label="类别" :options="[{ id: null, label: '未选择' }, ...categories]"
            option-value="id" option-label="label" emit-value map-options :disable="busy || !!pending || conflict" />

        </div>
        <CampusPointPicker label="拾获位置" :areas="areas" :latitude="fields.latitude" :longitude="fields.longitude" :disabled="busy || !!pending || conflict" @choose="point => { fields.latitude = point.latitude; fields.longitude = point.longitude; fields.areaId = point.areaId }" />
        <q-input v-model="fields.pickupPlace" outlined label="领取地点（物品当前保管地点）" placeholder="如图书馆服务台" />
        <q-input v-model="fields.contactLabel" outlined label="联系说明" hint="仅填写公共领取点或站内联系说明。" />
        <q-input v-model="fields.tags" outlined label="公开标签（选填）" placeholder="最多 5 个，用顿号分隔" />
        <div class="item-form-columns item-form-columns--dates">
          <q-input v-model="fields.start" outlined stack-label type="datetime-local" label="拾获开始时间（选填）" />
          <q-input v-model="fields.end" outlined stack-label type="datetime-local" label="拾获结束时间（选填）" />
        </div>
        <p class="muted">拾获时间使用北京时间，可将两个时间都留空。</p>
      </fieldset>
      <div class="item-form-actions">
        <q-btn v-if="conflict" unelevated color="primary" class="form-submit" label="读取最新信息" @click="load(false)" />
        <q-btn v-else unelevated color="primary" type="submit" class="form-submit" :disabled="busy" :label="uploadLabel" />
        <q-btn v-if="pending" flat color="primary" label="查看我的发布" to="/me/items" />
        <q-btn v-if="pending && !busy" flat color="negative" label="放弃重试" @click="abandonPending" />
      </div>
    </q-form>
  </section>
</template>
