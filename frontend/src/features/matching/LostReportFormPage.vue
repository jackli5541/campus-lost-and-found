<script setup lang="ts">
import CampusPointPicker from '../item-browse/CampusPointPicker.vue'
import PageBack from '../../components/PageBack.vue'
import { computed, onBeforeUnmount, onMounted, reactive, ref, shallowRef } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import ItemPhoto from '../../components/ItemPhoto.vue'
import { ApiError, errorMessage } from '../../services/api'
import { itemApi, type Area, type Category, type Upload } from '../../services/items'
import { matchingApi, type ReportDetail, type ReportInput } from '../../services/matching'
import { defaultNotice, noticeApi } from '../../services/notices'
import { useAuthStore } from '../../stores/auth'
import { registerAssistantForm } from '../assistant/assistantStore'
import { parseCampusInput, toCampusInput } from './reportDisplay'

const props = defineProps<{ id?: string }>()
const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const existing = shallowRef<ReportDetail>()
const categories = ref<Category[]>([])
const areas = ref<Area[]>([])
const loading = ref(true)
const saving = ref(false)
const publishPublicly = ref(true)
const publishingNotice = ref(false)
const uploading = ref(false)
const conflict = ref(false)
const failure = ref('')
const loadFailure = ref('')
const fieldError = ref<{ field: string; message: string }>()
const pending = shallowRef<{ key: string; input: ReportInput }>()
const form = ref<HTMLFormElement>()
const photoInput = ref<HTMLInputElement>()
const photoFile = shallowRef<File>()
const localPhoto = ref('')
const removedPhoto = ref(false)
const photoError = ref('')
const stagedPhoto = shallowRef<Upload>()
const photoPreview = computed(() => localPhoto.value || (removedPhoto.value ? '' : existing.value?.photoUrl))

function clearPhotoSelection() {
  if (localPhoto.value) URL.revokeObjectURL(localPhoto.value)
  localPhoto.value = ''
  photoFile.value = undefined
  stagedPhoto.value = undefined
}

function selectPhoto(event: Event) {
  const input = event.currentTarget as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  photoError.value = ''
  if (file.size > 5 * 1024 * 1024) {
    photoError.value = '图片大小不能超过 5 MB'
    return
  }
  clearPhotoSelection()
  removedPhoto.value = false
  photoFile.value = file
  localPhoto.value = URL.createObjectURL(file)
}

function removePhoto() {
  clearPhotoSelection()
  removedPhoto.value = !!existing.value?.photoUrl
  photoError.value = ''
}

let active = true
onBeforeUnmount(() => {
  active = false
  clearPhotoSelection()
})
const fields = reactive({
  categoryId: null as number | null,
  areaId: null as number | null,
  latitude: null as number | null, longitude: null as number | null,
  start: '',
  end: '',
  tags: '',
  proof: '',
})
const returnTo = computed(() => props.id
  ? { name: 'report-detail', params: { id: props.id } }
  : { name: 'my-reports' })
const readOnly = computed(() => !!existing.value && existing.value.report.status !== 'OPEN')
const fieldsLocked = computed(() => saving.value || !!pending.value || conflict.value)

registerAssistantForm({
  kind: 'report', path: route.path,
  apply(suggestion) {
    if (loading.value || loadFailure.value || readOnly.value || fieldsLocked.value) return false
    const areaId = suggestion.areaId !== null && areas.value.some(area => area.id === suggestion.areaId)
      ? suggestion.areaId : null
    const patch = {
      areaId: fields.latitude != null ? fields.areaId : (areaId ?? fields.areaId),
      start: suggestion.start || fields.start,
      end: suggestion.end || fields.end,
    }
    const changed = (fields.areaId !== null && fields.areaId !== patch.areaId)
      || (fields.start && fields.start !== patch.start) || (fields.end && fields.end !== patch.end)
    if (changed && !window.confirm('替换已填写的时间或校园区域？取消会保留当前表单。')) return false
    Object.assign(fields, patch)
    return true
  },
})

async function load() {
  loading.value = true
  loadFailure.value = ''
  conflict.value = false
  failure.value = ''
  fieldError.value = undefined
  const id = props.id
  try {
    const [availableCategories, availableAreas, detail] = await Promise.all([
      itemApi.categories(),
      itemApi.areas(),
      id ? auth.withSession(() => matchingApi.report(id)) : undefined,
    ])
    categories.value = availableCategories
    areas.value = availableAreas
    existing.value = detail
    if (detail) {
      const { report } = detail
      if (!categories.value.some(category => category.id === report.category.id)) {
        categories.value = [...categories.value, report.category]
      }
      Object.assign(fields, {
        categoryId: report.category.id,
        areaId: report.area.id,
        latitude: report.latitude ?? null, longitude: report.longitude ?? null,
        start: toCampusInput(report.lostStartAt),
        end: toCampusInput(report.lostEndAt),
        tags: report.publicTags.join('\n'),
        proof: detail.privateProof ?? '',
      })
    }
  } catch (error) {
    loadFailure.value = errorMessage(error)
  } finally {
    loading.value = false
  }
}

function invalid(field: string, message: string): undefined {
  fieldError.value = { field, message }
  const control = form.value?.elements.namedItem(field)
  if (control instanceof HTMLElement) {
    control.focus()
  }
  return undefined
}

function validatedInput(): ReportInput | undefined {
  if (fields.categoryId === null) {
    return invalid('category', '请选择物品类别')
  }
  if (fields.areaId === null || fields.latitude == null || fields.longitude == null) {
    return invalid('area', '请在地图上标记遗失位置')
  }
  const start = parseCampusInput(fields.start)
  const end = parseCampusInput(fields.end)
  const now = Date.now()
  if (fields.start && (!Number.isFinite(start) || start > now)) {
    return invalid('start', '开始时间须有效且不能晚于现在')
  }
  if (fields.end && (!Number.isFinite(end) || end > now || (fields.start && end < start))) {
    return invalid('end', '结束时间须有效、不能晚于现在，也不能早于开始时间')
  }
  const previous = existing.value?.report
  const tags = fields.tags.split('\n').map(tag => tag.normalize('NFKC').toLowerCase().trim()).filter(Boolean)
  const uniqueTags = previous && fields.tags === previous.publicTags.join('\n')
    ? previous.publicTags : [...new Set(tags)]
  if (!uniqueTags.length || uniqueTags.length > 5 || uniqueTags.some(tag => [...tag].length > 20)) {
    return invalid('tags', '请填写 1～5 个不同的公开特征，每项最多 20 个字符')
  }
  const privateProof = fields.proof.trim() || null
  return {
    categoryId: fields.categoryId,
    areaId: fields.areaId,
    latitude: fields.latitude, longitude: fields.longitude,
    lostStartAt: !fields.start ? null : previous && fields.start === toCampusInput(previous.lostStartAt)
      ? previous.lostStartAt : new Date(start).toISOString(),
    lostEndAt: !fields.end ? null : previous && fields.end === toCampusInput(previous.lostEndAt)
      ? previous.lostEndAt : new Date(end).toISOString(),
    ...(removedPhoto.value ? { photoMediaId: null } : {}),
    publicTags: uniqueTags,
    privateProof,
  }
}

async function save() {
  if (saving.value || conflict.value || readOnly.value) {
    return
  }
  failure.value = ''
  fieldError.value = undefined
  const input = pending.value?.input ?? validatedInput()
  if (!input) {
    return
  }
  const original = existing.value?.report
  saving.value = true
  photoError.value = ''
  try {
    if (!pending.value && photoFile.value) {
      try {
        uploading.value = true
        const previousUpload = stagedPhoto.value
        const file = photoFile.value
        if (!previousUpload || Date.parse(previousUpload.expiresAt) <= Date.now()) {
          stagedPhoto.value = await auth.withSession(csrf => matchingApi.uploadPhoto(file, csrf))
        }
        if (!active) return
        input.photoMediaId = stagedPhoto.value?.assetId
      } catch (error) {
        const oldMediaApi = error instanceof ApiError && error.status === 422
          && error.code === 'VALIDATION_FAILED' && error.message === '图片用途无效'
        photoError.value = oldMediaApi
          ? '当前后端版本还不支持寻物照片。照片仍保留在表单中，更新后端后可重新提交。'
          : errorMessage(error)
        return
      } finally {
        uploading.value = false
      }
    }
    const receipt = original
      ? await auth.withSession(csrf => matchingApi.update(original.id, original.version, input, csrf))
      : await publish(input)
    pending.value = undefined
    let publicationUnconfirmed = false
    if (!props.id && publishPublicly.value) {
      const category = categories.value.find(entry => entry.id === input.categoryId)?.label ?? '物品'
      const area = areas.value.find(entry => entry.id === input.areaId)?.label ?? '校园'
      publishingNotice.value = true
      try {
        const result = await auth.withSession(csrf => noticeApi.publish(receipt.id, defaultNotice(category, area, input.publicTags), csrf))
        publicationUnconfirmed = !result.notice?.visible
      } catch {
        publicationUnconfirmed = true
      } finally {
        publishingNotice.value = false
      }
    }
    if (active) await router.replace({ name: 'report-detail', params: { id: receipt.id },
      query: publicationUnconfirmed ? { notice: '1', publication: 'unconfirmed' } : undefined })
  } catch (error) {
    failure.value = errorMessage(error)
    if (error instanceof ApiError && (error.status === 0 || error.status >= 500)) {
      conflict.value = !!original
      failure.value = original
        ? '保存结果暂无法确认，请重新打开登记核对。'
        : '登记结果暂无法确认。可重试同一笔登记，或返回列表核对。'
    } else {
      pending.value = undefined
      if (error instanceof ApiError && error.code === 'MEDIA_UNAVAILABLE') stagedPhoto.value = undefined
      conflict.value = error instanceof ApiError && [404, 409].includes(error.status)
    }
  } finally {
    saving.value = false
  }
}

function publish(input: ReportInput) {
  const attempt = pending.value ?? { key: crypto.randomUUID(), input }
  pending.value = attempt
  return auth.withSession(csrf => matchingApi.create(attempt.input, attempt.key, csrf))
}

function fieldAccessibility(field: string) {
  if (fieldError.value?.field === field) {
    return { 'aria-invalid': 'true' as const, 'aria-errormessage': 'report-field-error' }
  }
  return {}
}

onMounted(load)
</script>

<template>
  <section class="match-page">
    <PageBack :fallback="returnTo" />
    <h1>{{ id ? '编辑寻物登记' : route.query.notice === '1' ? '发布寻物启事' : '登记寻物' }}</h1>
    <p v-if="id" class="muted">已发布公开启事时，修改类别、地图位置、遗失日期和公开特征也会更新启事。</p>
    <p v-if="loading" class="card state-card glass-surface" role="status">正在加载表单…</p>
    <div v-else-if="loadFailure" class="card state-card glass-surface">
      <p role="alert">{{ loadFailure }}</p>
      <button type="button" class="button secondary" @click="load">重试</button>
    </div>
    <p v-else-if="readOnly" class="card state-card glass-surface">当前登记状态无法编辑。</p>
    <form v-else ref="form" class="card match-panel report-form glass-surface" novalidate @submit.prevent="save">
      <fieldset :disabled="fieldsLocked">
        <div class="item-field">
          <span>物品照片（选填）</span>
          <input ref="photoInput" type="file" hidden accept="image/jpeg,image/png,image/webp" @change="selectPhoto" />
          <q-btn type="button" flat no-caps class="upload-zone" :disable="fieldsLocked"
            :aria-label="photoPreview ? '更换物品照片' : '添加物品照片'" @click="photoInput?.click()">
            <div v-if="photoPreview" class="upload-preview"><ItemPhoto :src="photoPreview" alt="寻物照片预览" eager /></div>
            <span class="upload-prompt">
              <q-icon :name="photoPreview ? 'photo_camera' : 'add_photo_alternate'" size="26px" />
              {{ photoPreview ? '更换物品照片' : '添加物品照片' }}
            </span>
          </q-btn>
          <span class="muted">发布寻物启事时照片将公开展示。支持 JPEG、PNG 和 WebP，最大 5 MB。</span>
          <q-btn v-if="photoPreview" type="button" flat color="negative" class="report-photo-remove" label="移除照片"
            :disable="fieldsLocked" @click="removePhoto" />
          <p v-if="photoError" class="field-error" role="alert">{{ photoError }}</p>
        </div>
        <div>
          <label class="item-field">
            物品类别
            <select v-model="fields.categoryId" name="category" required v-bind="fieldAccessibility('category')">
              <option :value="null" disabled>请选择</option>
              <option v-for="category in categories" :key="category.id" :value="category.id">{{ category.label }}</option>
            </select>
          </label>

        </div>
        <CampusPointPicker label="遗失位置" :areas="areas" :latitude="fields.latitude" :longitude="fields.longitude" :disabled="fieldsLocked" @choose="point => { fields.latitude = point.latitude; fields.longitude = point.longitude; fields.areaId = point.areaId }" />
        <div class="report-fields">
          <label class="item-field">
            遗失开始时间（选填）
            <input v-model="fields.start" name="start" type="datetime-local" step="any"
              v-bind="fieldAccessibility('start')" aria-describedby="report-time-zone" />
          </label>
          <label class="item-field">
            遗失结束时间（选填）
            <input v-model="fields.end" name="end" type="datetime-local" step="any"
              v-bind="fieldAccessibility('end')" aria-describedby="report-time-zone" />
          </label>
        </div>
        <p id="report-time-zone" class="muted">按北京时间填写。时间记不清可以留空，仍可匹配线索。</p>
        <label class="item-field">
          公开特征
          <textarea v-model="fields.tags" name="tags" rows="3" required
            v-bind="fieldAccessibility('tags')" aria-describedby="report-tag-help" />
          <span id="report-tag-help" class="muted">填写 1～5 项，例如颜色或材质。每项另起一行，用于匹配线索。</span>
        </label>
        <label class="item-field">
          私密特征（选填）
          <textarea v-model="fields.proof" name="proof" rows="3" autocomplete="off"
            v-bind="fieldAccessibility('proof')" aria-describedby="report-proof-help" />
          <span id="report-proof-help" class="muted">仅你可查看，用于日后核验物品归属。</span>
        </label>
        <div v-if="!id" class="report-visibility">
          <label><input v-model="publishPublicly" type="checkbox" aria-describedby="report-visibility-help" /> 同时公开寻物启事</label>
          <p id="report-visibility-help" class="muted">
            其他同学可在寻物列表和地图看到遗失标点、公开特征、照片和站内昵称。私密特征只对你可见。取消勾选后仍会自动匹配。
          </p>
        </div>
      </fieldset>
      <p v-if="fieldError" id="report-field-error" class="error-banner" role="alert">{{ fieldError.message }}</p>
      <p v-if="failure" class="error-banner" role="alert">{{ failure }}</p>
      <div class="match-actions">
        <button v-if="!conflict" class="button primary" :disabled="saving">
          {{ uploading ? '正在上传照片…' : publishingNotice ? '正在公开启事…' : saving ? '正在保存…' : pending ? '重试同一笔登记' : !id && publishPublicly ? '保存并公开' : '保存登记' }}
        </button>
        <RouterLink v-if="conflict" class="button secondary" :to="returnTo">
          {{ id ? '重新打开登记' : '查看我的寻物登记' }}
        </RouterLink>
      </div>
    </form>
  </section>
</template>

<style scoped>
.report-form fieldset {
  display: grid;
  gap: 14px;
  min-width: 0;
  margin: 0;
  padding: 0;
  border: 0;
}

.report-photo-remove { justify-self: start; }
.report-visibility { display: grid; gap: 4px; }
.report-visibility label { display: flex; align-items: center; gap: 8px; min-height: 44px; font-weight: 600; cursor: pointer; }
.report-visibility input { width: 18px; height: 18px; min-height: 0; accent-color: var(--primary); }

.report-fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

@media (max-width: 500px) {
  .report-fields {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
