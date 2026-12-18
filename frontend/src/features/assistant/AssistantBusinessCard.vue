<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import CampusPointPicker from '../item-browse/CampusPointPicker.vue'
import { RouterLink } from 'vue-router'
import { errorMessage } from '../../services/api'
import { itemApi, type Category, type Area, type ItemCard } from '../../services/items'
import { matchingApi, type MatchCandidate } from '../../services/matching'
import { claimApi } from '../../services/claims'
import { useAuthStore } from '../../stores/auth'
import { toCampusInput } from '../matching/reportDisplay'
import type { BusinessResult } from './assistantApi'
import LostNoticeManager from '../matching/LostNoticeManager.vue'
import { defaultNotice, lostDate, noticeApi } from '../../services/notices'

const props = defineProps<{ result: BusinessResult; initialPhoto?: File; requestKey: string }>()
const emit = defineEmits<{ completed: [message: string] }>()
const auth = useAuthStore()
const cards = computed<ItemCard[]>(() => props.result.type === 'search' ? props.result.data.items
  : props.result.type === 'detail' ? [props.result.data] : [])
const isReport = computed(() => props.result.type === 'report')
const isWrite = computed(() => isReport.value || props.result.type === 'publish')
const data = props.result.type === 'report' || props.result.type === 'publish' ? props.result.data : {}
const initial = data as Record<string, unknown>
const text = (field: string) => typeof initial[field] === 'string' ? initial[field] as string : ''
const id = (field: string) => Number.isInteger(initial[field]) ? initial[field] as number : null
const date = (field: string) => {
  const value = text(field)
  return value && Number.isFinite(Date.parse(value)) ? toCampusInput(value) : ''
}
const categoryId = ref<number | null>(id('categoryId'))
const areaId = ref<number | null>(id('areaId'))
const latitude = ref<number | null>(null)
const longitude = ref<number | null>(null)
const name = ref(text('name'))
const description = ref(text('description'))
const pickupPlace = ref(text('pickupPlace'))
const contactLabel = ref(text('contactLabel') || '请站内联系发布者')
const tags = ref(Array.isArray(initial.publicTags) ? initial.publicTags.filter(v => typeof v === 'string').join('，') : '')
const start = ref(date(isReport.value ? 'lostStartAt' : 'foundStartAt'))
const end = ref(date(isReport.value ? 'lostEndAt' : 'foundEndAt'))
const privateProof = ref('')
const publishPublicly = ref(true)
const publicationUnconfirmed = ref(false)
const photo = shallowRef(props.initialPhoto)
const photoPreview = ref('')
const suggestedLocation = ref(false)
watch(photo, (file) => {
  if (photoPreview.value) URL.revokeObjectURL(photoPreview.value)
  photoPreview.value = file ? URL.createObjectURL(file) : ''
}, { immediate: true })
onBeforeUnmount(() => { if (photoPreview.value) URL.revokeObjectURL(photoPreview.value) })
const categories = ref<Category[]>([])
const areas = ref<Area[]>([])
const loading = ref(false)
const saving = ref(false)
const saved = ref('')
const error = ref('')
const candidates = ref<MatchCandidate[]>([])
const claimProof = ref('')
const uploaded = ref<{ file: File; assetId: string }>()

async function catalog() {
  loading.value = true
  error.value = ''
  try {
    ;[categories.value, areas.value] = await Promise.all([itemApi.categories(), itemApi.areas()])
    if (!categories.value.some(x => x.id === categoryId.value)) categoryId.value = null
    const suggested = areas.value.find(x => x.id === areaId.value)
    if (!suggested) areaId.value = null
    else if (!isReport.value && latitude.value === null && longitude.value === null) {
      if (Number.isFinite(suggested.latitude) && Number.isFinite(suggested.longitude)) {
        latitude.value = suggested.latitude
        longitude.value = suggested.longitude
        suggestedLocation.value = true
      }
    }
  } catch (e) { error.value = errorMessage(e) }
  finally { loading.value = false }
}
onMounted(() => { if (isWrite.value) void catalog() })

function choosePhoto(event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (file) photo.value = file
}
async function confirmClaim() {
  if (props.result.type !== 'claim' || saving.value || saved.value || !auth.profile) return
  const { item, candidateId } = props.result.data
  if ([...claimProof.value.trim()].length < 10) { error.value = '请填写至少 10 个字符的归属核验线索'; return }
  saving.value = true
  error.value = ''
  try {
    const receipt = await auth.withSession(csrf => claimApi.apply(item.id, {
      expectedItemVersion: item.version, proof: claimProof.value.trim(), candidateId: candidateId || undefined,
    }, props.requestKey, csrf))
    saved.value = receipt.claim.id
    emit('completed', '认领申请已成功提交，编号 ' + receipt.claim.id)
  } catch (e) { error.value = errorMessage(e) }
  finally { saving.value = false }
}
async function confirm() {
  if (!isWrite.value || saving.value || saved.value || !auth.profile) return
  error.value = ''
  if (categoryId.value === null || areaId.value === null || latitude.value == null || longitude.value == null) { error.value = '请选择物品分类并在地图上标记位置'; return }
  const publicTags = tags.value.split(/[，,、\n]/).map(v => v.trim()).filter(Boolean)
  if (isReport.value && !publicTags.length) { error.value = '请填写至少一个公开特征'; return }
  if (!isReport.value && (!photo.value || !name.value.trim() || !description.value.trim() || !pickupPlace.value.trim() || !contactLabel.value.trim())) {
    error.value = '请补全拾获物名称、描述、领取地点、联系说明及照片'; return
  }
  if (Boolean(start.value) !== Boolean(end.value)) { error.value = '请同时填写起止时间，或全部留空'; return }
  const first = start.value ? new Date(start.value + '+08:00').toISOString() : null
  const last = end.value ? new Date(end.value + '+08:00').toISOString() : null
  if (first && last && (first > last || Date.parse(last) > Date.now())) { error.value = '请检查起止时间'; return }
  saving.value = true
  try {
    const receipt = await auth.withSession(async csrf => {
      let assetId: string | null = null
      const file = photo.value
      if (file) {
        if (uploaded.value?.file === file) assetId = uploaded.value.assetId
        else {
          const upload = isReport.value ? await matchingApi.uploadPhoto(file, csrf) : await itemApi.upload(file, csrf)
          assetId = upload.assetId
          uploaded.value = { file, assetId }
        }
      }
      if (isReport.value) return matchingApi.create({
        categoryId: categoryId.value!, areaId: areaId.value!, latitude: latitude.value, longitude: longitude.value, publicTags,
        lostStartAt: first, lostEndAt: last, privateProof: privateProof.value.trim() || null, photoMediaId: assetId,
      }, props.requestKey, csrf)
      return itemApi.publish({
        name: name.value.trim(), description: description.value.trim(), pickupPlace: pickupPlace.value.trim(),
        contactLabel: contactLabel.value.trim(), coverMediaId: assetId!, categoryId: categoryId.value,
        areaId: areaId.value, latitude: latitude.value, longitude: longitude.value, publicTags, foundStartAt: first, foundEndAt: last,
      }, props.requestKey, csrf)
    })
    let published = false
    if (isReport.value && publishPublicly.value) {
      const category = categories.value.find(entry => entry.id === categoryId.value)?.label ?? '物品'
      const area = areas.value.find(entry => entry.id === areaId.value)?.label ?? '校园'
      try {
        const result = await auth.withSession(csrf => noticeApi.publish(receipt.id, defaultNotice(category, area, publicTags), csrf))
        published = !!result.notice?.visible
      } catch { /* The private report is already saved. The notice manager can verify or retry. */ }
      publicationUnconfirmed.value = !published
    }
    saved.value = receipt.id
    emit('completed', isReport.value
      ? (published ? '寻物登记已保存并公开，编号 ' : '寻物登记已成功提交，编号 ') + receipt.id
      : '拾获物已成功发布，编号 ' + receipt.id)
    if (isReport.value) {
      try { candidates.value = (await matchingApi.candidates('seeker', receipt.id, 'NEW')).items }
      catch { /* 登记已经成功，后续可在详情查看匹配。 */ }
    }
  } catch (e) { error.value = errorMessage(e) }
  finally { saving.value = false }
}
</script>

<template>
  <LostNoticeManager v-if="result.type === 'notice'" :report-id="result.data.reportId" :expanded="true"
    :initial-title="result.data.title" :initial-description="result.data.description"
    @published="emit('completed', '公开寻物启事已发布，编号 ' + $event)" />
  <div v-else-if="result.type === 'notices'" class="business-card">
    <h3>公开寻物启事</h3>
    <p v-if="!result.data.items.length">暂无符合条件的公开启事。</p>
    <RouterLink v-for="notice in result.data.items" :key="notice.id" :to="{ name: 'notice-detail', params: { id: notice.id } }" class="business-item">
      <div><strong>{{ notice.title }}</strong><p>{{ notice.description }}</p><small>{{ notice.area.label }} · {{ lostDate(notice.lostFromDate, notice.lostToDate) }}</small></div>
    </RouterLink>
  </div>
  <div v-else-if="result.type === 'reports'" class="business-card">
    <h3>我的寻物登记</h3>
    <p v-if="!result.data.items.length">暂无寻物登记。</p>
    <RouterLink v-for="report in result.data.items" :key="report.id" :to="'/me/reports/' + report.id" class="business-item">
      <div><strong>{{ report.category.label }} · {{ report.area.label }}</strong>
        <p>{{ report.publicTags.join('、') }}</p><small>{{ { OPEN: '寻物中', VERIFYING: '核验中', FOUND: '已找到', CLOSED: '已关闭' }[report.status] }}</small></div>
    </RouterLink>
  </div>
  <div v-else-if="result.type === 'matches'" class="business-card">
    <h3>匹配线索</h3>
    <p v-if="!result.data.items.length">暂无待查看的匹配线索。</p>
    <RouterLink v-for="candidate in result.data.items.filter(c => c.item)" :key="candidate.id" :to="'/items/' + candidate.item!.id" class="business-item">
      <img v-if="candidate.item?.coverUrl" :src="candidate.item.coverUrl" alt="" />
      <div><strong>{{ candidate.item?.name }}</strong><p>{{ candidate.item?.description }}</p>
        <small>{{ candidate.item?.areaLabel }} · 匹配特征 {{ candidate.reason?.matchedTags.join('、') || '无' }}</small></div>
    </RouterLink>
  </div>
  <form v-else-if="result.type === 'claim'" class="business-card" @submit.prevent="confirmClaim">
    <h3>认领申请确认</h3>
    <RouterLink :to="'/items/' + result.data.item.id" class="business-item">
      <img v-if="result.data.item.coverUrl" :src="result.data.item.coverUrl" alt="" />
      <div><strong>{{ result.data.item.name }}</strong><p>{{ result.data.item.publicDescription }}</p></div>
    </RouterLink>
    <p v-if="saved" role="status">✓ 认领申请成功 <RouterLink :to="'/me/claims/' + saved">查看申请</RouterLink></p>
    <template v-else>
      <fieldset class="business-fields" :disabled="saving">
        <label>归属核验线索（仅提交给拾获者）<textarea v-model="claimProof" required maxlength="500" rows="3" /></label>
      </fieldset>
      <p v-if="error" role="alert" class="business-error">{{ error }}</p>
      <button class="button primary" type="submit" :disabled="saving || result.data.item.status !== 'OPEN'">{{ saving ? '正在申请…' : '确认申请认领' }}</button>
    </template>
  </form>
  <div v-else-if="!isWrite" class="business-card">
    <h3>{{ result.type === 'search' ? '拾获记录查询结果' : '拾获物详情' }}</h3>
    <p v-if="!cards.length">本次条件下没有查到记录，可尝试其他区域或关键词。</p>
    <RouterLink v-for="item in cards" :key="item.id" :to="'/items/' + item.id" class="business-item">
      <img v-if="item.coverUrl" :src="item.coverUrl" alt="" loading="lazy" />
      <div><strong>{{ item.name }}</strong><p>{{ item.publicDescription || item.description }}</p>
        <small>{{ item.area?.label || '未知区域' }} · {{ item.status === 'OPEN' ? '待认领' : item.status === 'CLAIMED' ? '已认领' : '交接中' }}</small></div>
    </RouterLink>
    <small v-if="result.type === 'search' && result.data.nextCursor">还有更多记录，可继续让助手调整条件查询。</small>
  </div>
  <div v-else class="business-card">
    <h3>{{ isReport ? '寻物登记确认' : '拾获物发布确认' }}</h3>
    <p v-if="saved" role="status">✓ {{ isReport ? '寻物登记成功' : '拾获物发布成功' }}
      <RouterLink :to="(isReport ? '/me/reports/' : '/items/') + saved">查看详情</RouterLink>
    </p>
    <form v-else class="business-fields" @submit.prevent="confirm">
      <p>请核对或修改以下信息，确认后直接提交。</p>
      <fieldset :disabled="saving || loading" class="business-fields">
        <template v-if="!isReport">
          <label>物品名称<input v-model="name" maxlength="40" required /></label>
          <label>公开描述<textarea v-model="description" maxlength="500" required rows="3" /></label>
          <label>领取地点<input v-model="pickupPlace" maxlength="100" required /></label>
          <label>联系说明<input v-model="contactLabel" maxlength="40" required /></label>
        </template>
        <label>物品分类<select v-model="categoryId" required><option :value="null">请选择</option><option v-for="c in categories" :key="c.id" :value="c.id">{{ c.label }}</option></select></label>
        <CampusPointPicker v-if="!loading" :label="isReport ? '遗失位置' : '拾获位置'" :areas="areas" :latitude="latitude" :longitude="longitude" :suggested-area-id="areaId" :disabled="saving || loading" @choose="point => { latitude = point.latitude; longitude = point.longitude; areaId = point.areaId; suggestedLocation = false }" />
        <p v-if="suggestedLocation" class="muted">已按所选区域中心预填建议位置，请核对地图并按实际拾获地点微调。</p>
        <label>公开特征（逗号分隔）<input v-model="tags" :required="isReport" /></label>
        <label>{{ isReport ? '遗失' : '拾获' }}时间开始（可选）<input v-model="start" type="datetime-local" /></label>
        <label>结束时间（可选）<input v-model="end" type="datetime-local" /></label>
        <label v-if="isReport">私密核验线索（可选，仅本次提交）<textarea v-model="privateProof" rows="2" /></label>
        <label>照片{{ isReport ? '（可选）' : '（必需）' }}<input type="file" accept="image/jpeg,image/png,image/webp" @change="choosePhoto" /><small v-if="photo">{{ photo.name }}（已选，可更换）</small>
          <img v-if="photoPreview" class="draft-photo" :src="photoPreview" alt="待发布照片预览" />
        </label>
        <div v-if="isReport">
          <label class="business-visibility"><input v-model="publishPublicly" type="checkbox" :aria-describedby="'assistant-visibility-' + requestKey" /> 同时公开寻物启事</label>
          <p :id="'assistant-visibility-' + requestKey" class="muted">公开后，其他同学可在寻物列表和地图看到遗失标点、公开特征、照片和站内昵称。私密核验线索只对你可见。</p>
        </div>
      </fieldset>
      <button v-if="!loading && !categories.length" type="button" class="button secondary" @click="catalog">重试加载分类和区域</button>
      <p v-if="error" role="alert" class="business-error">{{ error }}</p>
      <button type="submit" class="button primary" :disabled="saving || loading || !categories.length">{{ saving ? '正在提交…' : isReport ? (publishPublicly ? '确认登记并公开' : '确认登记') : '确认发布' }}</button>
    </form>
    <template v-if="saved && isReport">
      <p v-if="publicationUnconfirmed" role="status" class="business-error">登记已保存，暂未确认启事是否公开。可在下方核对或重新发布。</p>
      <LostNoticeManager v-if="result.type === 'report'" :report-id="saved" :expanded="publicationUnconfirmed"
        :initial-title="result.data.noticeTitle" :initial-description="result.data.noticeDescription"
        @published="emit('completed', '公开寻物启事已发布，编号 ' + $event)" />
      <h4>当前匹配线索</h4>
      <p v-if="!candidates.length">系统会持续匹配，可在登记详情查看最新线索。</p>
      <RouterLink v-for="candidate in candidates.filter(c => c.item)" :key="candidate.id" :to="'/items/' + candidate.item!.id" class="business-item">
        <img v-if="candidate.item?.coverUrl" :src="candidate.item.coverUrl" alt="" />
        <div><strong>{{ candidate.item?.name }}</strong><p>{{ candidate.item?.description }}</p></div>
      </RouterLink>
    </template>
  </div>
</template>

<style scoped>
.business-card { display: grid; gap: 10px; min-width: 0; }
h3, h4, p { margin: 0; }
h3, h4 { font-weight: 650; line-height: 1.4; }
h3 { font-size: 15px; }
h4 { font-size: 14px; color: var(--primary); }
.business-item { display: flex; gap: 10px; padding: 8px; border: 1px solid var(--border, #ddd); border-radius: 8px; color: inherit; text-decoration: none; }
.business-item:hover { border-color: var(--primary); background: var(--surface); }
.business-item img { width: 64px; height: 64px; object-fit: cover; border-radius: 6px; }
.business-item div { min-width: 0; overflow-wrap: anywhere; }
.business-item p { font-size: 12px; }
.business-fields { display: grid; gap: 8px; padding: 0; border: 0; min-width: 0; }
.draft-photo { width: 100%; max-height: 180px; object-fit: contain; border-radius: 8px; }
.business-fields label { display: grid; gap: 4px; font-size: 13px; }
.business-fields input, .business-fields select, .business-fields textarea { width: 100%; box-sizing: border-box; min-width: 0; border: 1px solid var(--border, #ccc); border-radius: 6px; padding: 7px; background: transparent; color: inherit; }
.business-card p[role="status"] { color: var(--claimed-ink); }
.business-card p[role="status"] a { color: var(--primary); }
.business-error { color: var(--error); }
.business-fields .business-visibility { display: flex; align-items: center; gap: 8px; min-height: 44px; }
.business-fields .business-visibility input { width: 18px; height: 18px; min-height: 0; accent-color: var(--primary); }
</style>
