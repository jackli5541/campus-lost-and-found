<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { errorMessage } from '../../services/api'
import { formatTime } from '../../services/items'
import { useAuthStore } from '../../stores/auth'
import { toCampusInput } from '../matching/reportDisplay'
import { assistantApi } from './assistantApi'
import { useAssistantStore, type AssistantResult, type RouteFields } from './assistantStore'
import { useAssistantRecording } from './useAssistantRecording'

const route = useRoute()
const auth = useAuthStore()
const assistant = useAssistantStore()
const recorder = useAssistantRecording()
const { audio, audioUrl, error: recordingError, recording, seconds, asking } = recorder
const panel = ref<HTMLElement>()
const history = ref<HTMLElement>()
const draft = ref('')
const image = shallowRef<File>()
const imageInput = ref<HTMLInputElement>()
const following = ref(true)
const full = ref(false)
const consent = ref(false)
const failure = ref('')
const active = shallowRef<AbortController>()
const busy = computed(() => !!active.value)
const account = computed(() => auth.status === 'user' ? auth.profile?.id : undefined)
const viewportHeight = ref(0)
let trigger: HTMLElement | null = null

type Entry = {
  id: string
  input: string
  source: string | null
  result: AssistantResult
  target: string | null
  fields: RouteFields
  applied: boolean
}
const entries = ref<Entry[]>([])
const phaseLabel = { LAST_POSSESSED: '最后确认持有', PASSED: '经过', FIRST_MISSING: '首次发现遗失' }

const pageSource = computed(() => {
  switch (route.name) {
    case 'items': return '失物招领'
    case 'map': return '校园地图'
    case 'item-new': return '发布拾获物'
    case 'item-edit': return '编辑拾获物'
    case 'item-detail':
      return assistant.publicItem?.id === route.params.id ? assistant.publicItem.title : '拾获物详情'
    case 'report-new': case 'report-edit': return '寻物登记表单'
    default: return '站内页面'
  }
})
const currentForm = computed(() => assistant.form?.path === route.path ? assistant.form : undefined)
const formImage = computed(() => currentForm.value?.kind === 'item' ? currentForm.value.selectedImage() : undefined)
const suggestions = computed(() => {
  if (following.value && currentForm.value?.kind === 'item') {
    return ['用我选的照片生成描述', '描述照片里物品的公开外观']
  }
  if (following.value && currentForm.value?.kind === 'report') {
    return ['我最后一次确认物品还在是……', '我发现物品不见之前经过了……']
  }
  return ['根据照片生成拾获描述', '帮我回忆可能遗失的路线']
})
const selectedMode = computed(() => {
  if (assistant.mode !== 'auto') return assistant.mode
  if (image.value) return 'describe'
  if (/照片|图片|生成描述|外观/.test(draft.value)) return 'describe'
  if (draft.value.trim() && ((following.value && currentForm.value?.kind === 'report')
      || /遗失|丢|经过|不见|路线|确认|之后|之前/.test(draft.value))) return 'route'
  return 'auto'
})

function resetMaterial() {
  draft.value = ''
  image.value = undefined
  if (imageInput.value) imageInput.value.value = ''
  recorder.cancel()
  consent.value = false
  failure.value = ''
}

function cancel() {
  active.value?.abort()
  active.value = undefined
}

function clearConversation() {
  cancel()
  resetMaterial()
  entries.value = []
}

watch(account, clearConversation, { flush: 'sync' })
watch(() => assistant.mode, resetMaterial, { flush: 'sync' })
watch(() => assistant.open, async open => {
  if (open) {
    trigger = document.activeElement instanceof HTMLElement ? document.activeElement : null
    await nextTick()
    panel.value?.focus({ preventScroll: true })
  } else {
    full.value = false
    trigger?.focus({ preventScroll: true })
  }
})

function updateViewport() {
  viewportHeight.value = window.visualViewport?.height ?? window.innerHeight
}
onMounted(() => {
  updateViewport()
  window.visualViewport?.addEventListener('resize', updateViewport)
})
onBeforeUnmount(() => {
  cancel()
  window.visualViewport?.removeEventListener('resize', updateViewport)
})

function close() {
  if ((recording.value || asking.value)
      && !window.confirm('关闭面板会取消本次录音，是否继续？')) return
  if (recording.value || asking.value) recorder.cancel()
  assistant.open = false
}

function attach(file: File | undefined) {
  if (!file) return
  if (file.size > 5 * 1024 * 1024 || !['image/jpeg', 'image/png', 'image/webp'].includes(file.type)) {
    failure.value = '请选择 5 MB 以内的 JPEG、PNG 或 WebP 图片'
    return
  }
  image.value = file
  consent.value = false
  failure.value = ''
}

function removeAttachment() {
  image.value = undefined
  if (imageInput.value) imageInput.value.value = ''
  consent.value = false
}

async function run(type: 'describe' | 'route' | 'transcribe') {
  if (!account.value || busy.value || (type !== 'transcribe' && recording.value)) return
  if (!consent.value) {
    failure.value = '请确认同意发送本次选中的材料'
    return
  }
  const text = draft.value.trim()
  const file = image.value
  const clip = audio.value
  const source = following.value ? pageSource.value : null
  const target = currentForm.value
  if ((type === 'describe' && !file) || (type === 'route' && !text) || (type === 'transcribe' && !clip)) {
    failure.value = type === 'describe' ? '请先选择一张物品图片' : '请先提供需要处理的内容'
    return
  }
  failure.value = ''
  const job = new AbortController()
  active.value = job
  try {
    if (type === 'transcribe' && clip) {
      const result = await auth.withSession(csrf => assistantApi.transcribe(clip, csrf, job.signal))
      if (active.value !== job) return
      draft.value = [draft.value.trim(), result.transcript].filter(Boolean).join('\n')
      recorder.clearAudio()
      consent.value = false
      failure.value = '请核对转写文字，确认后再发送分析'
      return
    }

    let result: AssistantResult
    if (type === 'describe' && file) {
      const output = await auth.withSession(csrf => assistantApi.describe(file, csrf, job.signal))
      result = { type: 'description', description: output.description }
    } else {
      const output = await auth.withSession(csrf => assistantApi.route(text, csrf, job.signal))
      result = { type: 'route', draft: output }
    }
    if (active.value !== job) return
    entries.value.push({
      id: crypto.randomUUID(),
      input: result.type === 'description' ? '生成拾获描述' : text,
      source,
      target: result.type === 'description' && target?.kind === 'item'
        || result.type === 'route' && target?.kind === 'report' ? target.path : null,
      result,
      fields: {
        areaId: null,
        start: result.type === 'route' && result.draft.window ? toCampusInput(result.draft.window.start) : '',
        end: result.type === 'route' && result.draft.window ? toCampusInput(result.draft.window.end) : '',
      },
      applied: false,
    })
    resetMaterial()
    await nextTick()
    if (history.value) history.value.scrollTop = history.value.scrollHeight
  } catch (error) {
    if (active.value === job) failure.value = errorMessage(error)
  } finally {
    if (active.value === job) active.value = undefined
  }
}

function send() {
  if (draft.value.trim() === '/') return
  if (selectedMode.value === 'auto') {
    failure.value = '你想从图片生成拾获描述，还是根据行程回忆遗失路线？请选择任务。'
    return
  }
  void run(selectedMode.value)
}

function canApply(entry: Entry) {
  return currentForm.value?.kind === (entry.result.type === 'description' ? 'item' : 'report')
    && (entry.target === null || entry.target === route.path)
}

function apply(entry: Entry) {
  const target = currentForm.value
  if (!target || !canApply(entry) || !account.value) return
  if (entry.result.type === 'description' && target.kind === 'item') {
    const value = entry.result.description.trim()
    if ([...value].length < 5 || [...value].length > 500) {
      failure.value = '请将描述调整为 5～500 个字符'
      return
    }
    entry.applied = target.apply(value)
  } else if (entry.result.type === 'route' && target.kind === 'report') {
    const { start, end, areaId } = entry.fields
    if (!start && !end && areaId === null) {
      failure.value = '请选择一个区域或填写起止时间'
      return
    }
    if (start || end) {
      const first = Date.parse(start + '+08:00')
      const last = Date.parse(end + '+08:00')
      if (!Number.isFinite(first) || !Number.isFinite(last) || first > last || last > Date.now()) {
        failure.value = '请填写有效的起止时间，结束时间不能早于开始或晚于现在'
        return
      }
    }
    entry.applied = target.apply(entry.fields)
  }
  if (entry.applied) failure.value = ''
}

function routeAreas(entry: Entry) {
  if (entry.result.type !== 'route') return []
  const areas = entry.result.draft.timeline.flatMap(node => node.area ? [node.area] : [])
  return [...new Map(areas.map(area => [area.id, area])).values()]
}

function startRecording() {
  if (assistant.mode !== 'route') {
    const previous = draft.value
    assistant.mode = 'route'
    draft.value = previous
  }
  void recorder.start()
}

function markerPosition(area: { latitude: number; longitude: number }, areas: ReturnType<typeof routeAreas>) {
  const west = Math.min(...areas.map(value => value.longitude))
  const east = Math.max(...areas.map(value => value.longitude))
  const south = Math.min(...areas.map(value => value.latitude))
  const north = Math.max(...areas.map(value => value.latitude))
  return {
    left: (west === east ? 50 : 16 + 68 * (area.longitude - west) / (east - west)) + '%',
    top: (south === north ? 50 : 18 + 64 * (north - area.latitude) / (north - south)) + '%',
  }
}

function reviseRoute(input: string) {
  assistant.mode = 'route'
  draft.value = input
  consent.value = false
}
</script>

<template>
  <aside v-if="assistant.open" id="assistant-panel" ref="panel" class="assistant-panel card"
    :class="{ 'assistant-full': full }" :style="{ '--assistant-viewport': viewportHeight + 'px' }"
    aria-label="寻物助手" tabindex="-1" @keydown.esc.prevent="close">
    <header class="assistant-heading">
      <h2>寻物助手</h2>
      <button type="button" class="button secondary assistant-expand" @click="full = !full">
        {{ full ? '缩小' : '展开' }}
      </button>
      <button type="button" class="button secondary" @click="close">收起</button>
    </header>
    <div class="assistant-source">
      <span>{{ following ? '当前页面 · ' + pageSource : '已暂停页面跟随' }}</span>
      <button type="button" class="link-button" :aria-pressed="following" @click="following = !following">
        {{ following ? '暂停跟随' : '恢复跟随' }}
      </button>
    </div>

    <div ref="history" class="assistant-history">
      <div v-if="!entries.length" class="assistant-suggestions">
        <button v-for="suggestion in suggestions" :key="suggestion" type="button" class="button secondary"
          :disabled="busy" @click="draft = suggestion">{{ suggestion }}</button>
      </div>
      <article v-for="entry in entries" :key="entry.id" class="assistant-result">
        <p class="assistant-user">{{ entry.input }}</p>
        <p v-if="entry.source" class="muted">发送时页面 · {{ entry.source }}</p>
        <template v-if="entry.result.type === 'description'">
          <label class="item-field">图片描述草稿
            <textarea v-model="entry.result.description" rows="4" maxlength="500" />
          </label>
        </template>
        <template v-else>
          <h3>可能的排查路线</h3>
          <ol v-if="entry.result.draft.timeline.length">
            <li v-for="(node, index) in entry.result.draft.timeline" :key="index">
              <strong>{{ phaseLabel[node.phase] }}{{ node.placeText ? ' · ' + node.placeText : '' }}</strong>
              <p>依据 · {{ node.evidence }}</p>
              <time v-if="node.occurredAt" :datetime="node.occurredAt">{{ formatTime(node.occurredAt) }}</time>
              <p v-if="node.area" class="muted">校园地标 · {{ node.area.label }}</p>
            </li>
          </ol>
          <p v-else>暂未找到可以核对的行程节点。</p>
          <p v-if="entry.result.draft.question">{{ entry.result.draft.question }}</p>
          <button type="button" class="link-button" :disabled="busy" @click="reviseRoute(entry.input)">补充这段行程</button>
          <div v-if="routeAreas(entry).length" class="assistant-map" aria-label="校园候选区域示意图">
            <span class="muted">↑ 北</span>
            <button v-for="(area, index) in routeAreas(entry)" :key="area.id" type="button" class="assistant-marker"
              :style="markerPosition(area, routeAreas(entry))" :aria-label="area.label"
              :aria-pressed="entry.fields.areaId === area.id" @click="entry.fields.areaId = area.id">{{ index + 1 }}</button>
          </div>
          <label v-if="routeAreas(entry).length" class="item-field">主排查区域
            <select v-model="entry.fields.areaId">
              <option :value="null">暂不选择</option>
              <option v-for="area in routeAreas(entry)" :key="area.id" :value="area.id">{{ area.label }}</option>
            </select>
          </label>
          <div class="assistant-times">
            <label class="item-field">可能遗失起点<input v-model="entry.fields.start" type="datetime-local" /></label>
            <label class="item-field">可能遗失终点<input v-model="entry.fields.end" type="datetime-local" /></label>
          </div>
        </template>
        <button v-if="canApply(entry)" type="button" class="button primary" @click="apply(entry)">确认回填</button>
        <RouterLink v-else class="button secondary" :to="entry.target ?? (entry.result.type === 'description'
          ? '/items/new' : '/me/reports/new')">前往对应表单</RouterLink>
        <p v-if="entry.applied" role="status">已填入表单，请核对后自行提交。</p>
      </article>
    </div>

    <p v-if="!account" class="assistant-login">
      <RouterLink class="button secondary" :to="{ name: 'login', query: { next: route.fullPath } }">登录后使用</RouterLink>
    </p>
    <form v-else class="assistant-composer" @submit.prevent="send">
      <p v-if="failure || recordingError" role="status" class="notice">{{ failure || recordingError }}</p>
      <label class="item-field">消息
        <textarea v-model="draft" rows="2" maxlength="3000" :disabled="busy"
          placeholder="输入行程或输入 / 选择任务" @focus="full = true" />
      </label>
      <div class="assistant-actions" :class="{ 'assistant-skill-open': draft.trim() === '/' }">
        <label class="item-field">任务
          <select v-model="assistant.mode" :disabled="busy">
            <option value="auto">自动</option>
            <option value="describe">生成拾获描述</option>
            <option value="route">回忆遗失路线</option>
          </select>
        </label>
        <label v-if="assistant.mode !== 'route'" class="item-field">选择图片
          <input ref="imageInput" type="file" accept="image/jpeg,image/png,image/webp" :disabled="busy"
            @change="attach(($event.target as HTMLInputElement).files?.[0])" />
        </label>
        <button v-if="formImage && !image && assistant.mode !== 'route'" :disabled="busy" type="button"
          class="link-button" @click="attach(formImage)">使用发布表单所选图片</button>
      </div>
      <div v-if="draft.trim() === '/'" class="assistant-actions" aria-label="可选任务">
        <button type="button" class="button secondary" @click="assistant.mode = 'describe'">生成拾获描述</button>
        <button type="button" class="button secondary" @click="assistant.mode = 'route'">回忆遗失路线</button>
      </div>
      <p v-if="image">{{ image.name }} <button type="button" class="link-button" :disabled="busy"
        @click="removeAttachment">移除图片</button></p>
      <div v-if="assistant.mode !== 'describe'" class="assistant-actions">
        <button v-if="!recording && !audio" type="button" class="button secondary" :disabled="busy || asking"
          @click="startRecording">{{ asking ? '等待麦克风权限' : '录音回忆行程' }}</button>
        <template v-if="recording">
          <span role="status">录音中 {{ seconds }} / 60 秒</span>
          <button type="button" class="button secondary" @click="recorder.stop()">停止</button>
          <button type="button" class="link-button" @click="recorder.cancel()">取消录音</button>
        </template>
        <template v-if="audio">
          <audio :src="audioUrl" controls aria-label="待确认录音" />
          <button type="button" class="button secondary" :disabled="busy" @click="run('transcribe')">确认转写</button>
          <button type="button" class="link-button" :disabled="busy" @click="recorder.cancel()">取消或重录</button>
        </template>
      </div>
      <label class="assistant-consent">
        <input v-model="consent" type="checkbox" :disabled="busy" />
        同意把这次选择的图片、行程或确认转写的录音发送给模型
      </label>
      <div class="assistant-actions">
        <button class="button primary" type="submit" :disabled="busy || recording">{{ busy ? '正在处理…' : '发送' }}</button>
        <button v-if="busy" type="button" class="button secondary" @click="cancel">取消等待</button>
        <button v-else-if="entries.length" type="button" class="link-button" @click="clearConversation">新对话</button>
      </div>
    </form>
  </aside>
</template>

<style scoped>
.assistant-panel { display: flex; flex-direction: column; gap: 9px; overflow-y: auto; min-width: 0; padding: 12px; }
.assistant-heading, .assistant-source, .assistant-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.assistant-heading h2 { margin-right: auto; }
.assistant-source { justify-content: space-between; color: var(--muted); overflow-wrap: anywhere; }
.assistant-history { flex: 1 1 auto; overflow-y: auto; min-height: 80px; }
.assistant-suggestions, .assistant-result, .assistant-composer { display: grid; gap: 8px; }
.assistant-result { margin-bottom: 10px; padding: 10px; border-radius: 10px; background: var(--canvas); overflow-wrap: anywhere; }
.assistant-result h3, .assistant-result ol { margin: 0; }
.assistant-result ol { padding-left: 20px; }
.assistant-user { white-space: pre-wrap; padding: 8px; background: var(--accent); color: var(--on-accent); border-radius: var(--radius-small); }
.assistant-composer { overflow-y: auto; max-height: 60%; }
.assistant-composer textarea, .assistant-composer input, .assistant-composer audio { max-width: 100%; }
.assistant-composer input[type=file] { width: min(100%, 230px); }
.assistant-consent { display: flex; align-items: center; gap: 8px; min-height: 44px; }
.assistant-consent input { width: 20px; height: 20px; flex-shrink: 0; }
.assistant-times { display: grid; gap: 8px; }
.assistant-map {
  min-height: 126px;
  position: relative;
  padding: 6px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: var(--surface);
}
.assistant-marker {
  position: absolute;
  transform: translate(-50%, -50%);
  min-height: 44px;
  min-width: 44px;
  border: 1px solid var(--primary);
  border-radius: 50%;
  color: var(--primary);
  background: var(--surface);
}
.assistant-marker[aria-pressed=true] { color: white; background: var(--primary); }
@media (min-width: 1150px) {
  .assistant-panel { position: sticky; top: 73px; height: min(780px, calc(100dvh - 150px)); margin: 14px 14px 0 0; width: 380px; }
  .assistant-expand { display: none; }
}
@media (max-width: 1149px) {
  .assistant-panel {
    position: fixed;
    inset: auto 0 max(66px, calc(66px + env(safe-area-inset-bottom))) 0;
    z-index: 4;
    height: min(67dvh, calc(var(--assistant-viewport) - 72px));
    border-radius: 16px 16px 0 0;
  }
  .assistant-panel.assistant-full {
    top: 0;
    bottom: auto;
    border-radius: 0;
    height: min(100dvh, var(--assistant-viewport));
  }
}
</style>
