<script setup lang="ts">
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { errorMessage } from '../../services/api'
import { formatTime } from '../../services/items'
import { useAuthStore } from '../../stores/auth'
import { toCampusInput } from '../matching/reportDisplay'
import { assistantApi, type AssistantSkill } from './assistantApi'
import { useAssistantStore, type AssistantResult, type RouteFields } from './assistantStore'
import { useAssistantRecording } from './useAssistantRecording'
import AssistantBusinessCard from './AssistantBusinessCard.vue'

const AssistantMarkdown = defineAsyncComponent(() => import('./AssistantMarkdown.vue'))
const route = useRoute()
const auth = useAuthStore()
const assistant = useAssistantStore()
const recorder = useAssistantRecording()
const { audio, audioUrl, error: recordingError, recording, seconds, asking } = recorder
const panel = ref<HTMLElement>()
const history = ref<HTMLElement>()
const draft = ref('')
const image = shallowRef<File>()
const latestPhoto = shallowRef<File>()
const imageInput = ref<HTMLInputElement>()
const messageInput = ref<HTMLTextAreaElement>()
const following = ref(true)
const full = ref(false)
const consent = ref(false)
const failure = ref('')
const active = shallowRef<AbortController>()
const busy = computed(() => !!active.value)
const account = computed(() => auth.status === 'user' ? auth.profile?.id : undefined)
const viewportHeight = ref(0)
const popup = ref<'skills' | 'describe' | 'route' | 'image' | null>(null)
let trigger: HTMLElement | null = null
let scrollPending = false
let replyFrame = 0
let bufferedAnswer = ''

type Entry = {
  id: string
  result: AssistantResult
  target: string | null
  fields: RouteFields
  applied: boolean
  photo?: File
  completed?: boolean
  superseded?: boolean
}
type Message = { id: string; input: string; source: string | null; imageName: string | null }
type Exchange = Message & { answer: string; memory: string; cards: Entry[] }
const exchanges = ref<Exchange[]>([])
const pending = ref<Message>()
const pendingAnswer = ref('')
const runningTools = ref(false)
const toolStatus = ref('')
const toolNames: Record<string, string> = {
  describe_item: '识别照片', analyze_lost_route: '分析遗失路线', get_catalog: '查询校园目录',
  search_items: '搜索拾获物', get_item_detail: '查看物品详情', get_my_reports: '查询寻物登记',
  find_matches: '查找匹配线索', prepare_lost_report: '准备寻物登记', prepare_found_item: '准备拾获发布',
  prepare_claim: '准备认领申请',
  search_lost_notices: '搜索公开寻物启事', prepare_public_notice: '准备公开寻物启事',
}
const phaseLabel = { LAST_POSSESSED: '最后确认持有', PASSED: '经过', FIRST_MISSING: '首次发现遗失' }
const skills = [
  { id: 'describe' as const, icon: 'photo_camera', label: '根据照片生成拾获描述', detail: '识别物品外观，生成可编辑的描述草稿' },
  { id: 'route' as const, icon: 'route', label: '帮我回忆可能遗失的路线', detail: '根据行程梳理遗失时间和排查区域' },
]

const pageSource = computed(() => {
  switch (route.name) {
    case 'items': return '失物招领'
    case 'notices': case 'notice-detail': return '公开寻物启事'
    case 'map': return '校园地图'
    case 'item-new': return '发布拾获物'
    case 'item-edit': return '编辑拾获物'
    case 'item-detail':
      return assistant.publicItem?.id === route.params.id ? assistant.publicItem.title : '拾获物详情'
    case 'report-new': case 'report-edit': return '寻物登记表单'
    case 'my-comments': return '我的评论'
    case 'profile': return '我的'
    case 'my-items': return '我的发布'
    case 'my-reports': return '我的寻物登记'
    case 'report-detail': return '寻物登记详情'
    case 'conversations': case 'conversation': return '我的留言'
    case 'my-claims': return '我的认领'
    case 'claim-apply': case 'claim-detail': case 'item-claims': return '认领交接'
    case 'item-candidates': return '匹配线索'
    default: return '站内页面'
  }
})
const currentForm = computed(() => assistant.form?.path === route.path ? assistant.form : undefined)
const formImage = computed(() => currentForm.value?.kind === 'item' ? currentForm.value.selectedImage() : undefined)
const selectedSkill = computed(() => skills.find(skill => skill.id === assistant.mode))
const popupTitle = computed(() => popup.value === 'skills' ? '可用技能'
  : popup.value === 'image' ? '添加图片' : selectedSkill.value?.label)
const canSend = computed(() => !busy.value && !recording.value && !asking.value && !audio.value
  && (draft.value.trim().length > 0 || !!image.value))

function resetMaterial() {
  draft.value = ''
  image.value = undefined
  if (imageInput.value) imageInput.value.value = ''
  recorder.cancel()
  failure.value = ''
  assistant.mode = 'auto'
  popup.value = null
}

function cancel() {
  active.value?.abort()
  clearReplyBuffer()
  active.value = undefined
  pending.value = undefined
  pendingAnswer.value = ''
  runningTools.value = false
}

function stopReply() {
  flushReplyBuffer()
  if (!pendingAnswer.value) {
    cancel()
    return
  }
  active.value?.abort()
  active.value = undefined
  failure.value = '已停止生成，可以重新发送'
}

function clearConversation() {
  cancel()
  resetMaterial()
  consent.value = false
  exchanges.value = []
  latestPhoto.value = undefined
}

watch(account, clearConversation, { flush: 'sync' })
watch(() => route.path, () => {
  if (assistant.open && route.name === 'item-detail' && window.matchMedia('(max-width: 1149px)').matches) {
    close()
  }
})
watch(() => assistant.open, async open => {
  if (open) {
    trigger = document.activeElement instanceof HTMLElement ? document.activeElement : null
    await nextTick()
    panel.value?.focus({ preventScroll: true })
    if (scrollPending) scrollToEnd()
  } else {
    if (asking.value) recorder.cancel()
    if (recording.value) recorder.stop()
    if (panel.value?.contains(document.activeElement)) trigger?.focus({ preventScroll: true })
  }
})

watch(draft, value => {
  if (value.trim() === '/') popup.value = 'skills'
})

function scrollToEnd() {
  scrollPending = !assistant.open
  if (!assistant.open) return
  void nextTick(() => {
    if (history.value) history.value.scrollTop = history.value.scrollHeight
  })
}

function followReply() {
  const log = history.value
  if (!assistant.open || (log && log.scrollHeight - log.scrollTop - log.clientHeight < 64)) scrollToEnd()
}

function clearReplyBuffer() {
  if (replyFrame) cancelAnimationFrame(replyFrame)
  replyFrame = 0
  bufferedAnswer = ''
}

function flushReplyBuffer() {
  const delta = bufferedAnswer
  clearReplyBuffer()
  if (!delta) return
  followReply()
  pendingAnswer.value += delta
}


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
  assistant.open = false
}

function escapePanel() {
  if (popup.value) popup.value = null
  else close()
}

function selectSkill(skill: Exclude<AssistantSkill, 'auto'>) {
  assistant.mode = skill
  if (draft.value.trim() === '/') draft.value = ''
  popup.value = skill
  failure.value = ''
}

function focusMessage() {
  popup.value = null
  void nextTick(() => messageInput.value?.focus())
}

function clearSkill() {
  assistant.mode = 'auto'
  popup.value = null
}

function attach(file: File | undefined) {
  if (!file) return
  if (file.size > 5 * 1024 * 1024 || !['image/jpeg', 'image/png', 'image/webp'].includes(file.type)) {
    failure.value = '请选择 5 MB 以内的 JPEG、PNG 或 WebP 图片'
    return
  }
  image.value = file
  failure.value = ''
  popup.value = null
}

function removeAttachment() {
  image.value = undefined
  if (imageInput.value) imageInput.value.value = ''
}

async function transcribe() {
  if (!account.value || busy.value || !audio.value) return
  if (!consent.value) {
    failure.value = '请先勾选发送确认'
    return
  }
  const clip = audio.value
  failure.value = ''
  const job = new AbortController()
  active.value = job
  try {
    const result = await auth.withSession(csrf => assistantApi.transcribe(clip, csrf, job.signal))
    if (active.value !== job) return
    draft.value = [draft.value.trim(), result.transcript].filter(Boolean).join('\n')
    recorder.clearAudio()
    failure.value = '请核对转写文字，确认后再发送'
    focusMessage()
  } catch (error) {
    if (active.value === job) failure.value = errorMessage(error)
  } finally {
    if (active.value === job) active.value = undefined
  }
}

async function send() {
  if (!account.value || !canSend.value || draft.value.trim() === '/') return
  if (assistant.mode === 'describe' && !image.value) {
    popup.value = 'describe'
    failure.value = '请先选择一张物品图片'
    return
  }
  if (!consent.value) {
    failure.value = '请先勾选发送确认'
    return
  }
  const file = image.value
  const previous = exchanges.value.at(-1)
  const unfinishedPublish = previous?.cards.find(entry => entry.result.type === 'publish' && !entry.completed && !entry.superseded)
  const askedForPhoto = previous && /发布|拾获/.test(previous.input)
    && /上传|添加|提供|选择/.test(previous.answer) && /照片|图片/.test(previous.answer)
  const continuePublish = !!file && !draft.value.trim() && assistant.mode === 'auto'
    && (!!unfinishedPublish || !!askedForPhoto)
  const text = draft.value.trim() || (continuePublish
    ? '这是刚才要发布的物品照片，请根据此前的信息继续完善发布确认卡，结合照片补齐需要的公开外观描述。'
    : '请根据照片生成拾获描述')
  const target = following.value ? currentForm.value : undefined
  const message: Message = {
    id: crypto.randomUUID(), input: text, source: following.value ? pageSource.value : null,
    imageName: file?.name ?? null,
  }
  const job = new AbortController()
  active.value = job
  failure.value = ''
  popup.value = null
  pending.value = message
  clearReplyBuffer()
  pendingAnswer.value = ''
  runningTools.value = false
  scrollToEnd()
  const skill = file && !draft.value.trim() && assistant.mode === 'auto' && !continuePublish ? 'describe' : assistant.mode
  try {
    const output = await auth.withSession(csrf => assistantApi.chat({
      history: exchanges.value.slice(-8).map(exchange => ({ user: exchange.imageName ? exchange.input.slice(0, 2970) + "\n[本轮已上传物品照片]" : exchange.input, assistant: exchange.memory })),
      text, skill, page: message.source,
    }, file, csrf, job.signal, delta => {
      if (active.value !== job) return
      bufferedAnswer += delta
      if (!replyFrame) replyFrame = requestAnimationFrame(flushReplyBuffer)
    }, names => {
      if (active.value !== job) return
      clearReplyBuffer()
      pendingAnswer.value = ''
      runningTools.value = true
      toolStatus.value = names.map(name => toolNames[name] || '处理工具').join('、')
    }, () => {
      if (active.value !== job) return
      runningTools.value = true
      toolStatus.value = '排队等待'
    }))
    if (active.value !== job) return
    const cards = output.results.map(result => ({
      id: crypto.randomUUID(), result,
      target: result.type === 'description' && target?.kind === 'item'
        || result.type === 'route' && target?.kind === 'report' ? target.path : null,
      fields: {
        areaId: null,
        start: result.type === 'route' && result.draft.window ? toCampusInput(result.draft.window.start) : '',
        end: result.type === 'route' && result.draft.window ? toCampusInput(result.draft.window.end) : '',
      },
      applied: false,
      photo: result.type === 'report' || result.type === 'publish'
        ? file ?? (result.data.usePreviousPhoto ? latestPhoto.value : undefined) : undefined,
    })) satisfies Entry[]
    const memory = [output.answer, ...output.results.map(result => JSON.stringify(result, (key, value) =>
      ['coverUrl', 'photoUrl', 'publisher', 'contactLabel', 'publicDescription', 'privateProof', 'proof', 'avatarUrl'].includes(key) ? undefined : value))]
      .join('\n').slice(0, 6000)
    followReply()
    if (continuePublish && unfinishedPublish && cards.some(entry => entry.result.type === 'publish')) {
      unfinishedPublish.superseded = true
    }
    exchanges.value.push({ ...message, answer: output.answer, memory, cards })
    if (file) latestPhoto.value = file
    resetMaterial()
  } catch (error) {
    if (active.value === job) failure.value = errorMessage(error)
  } finally {
    if (active.value === job) {
      flushReplyBuffer()
      active.value = undefined
      if (!failure.value || !pendingAnswer.value) pending.value = undefined
    }
  }
}

function canApply(entry: Entry) {
  if (entry.result.type !== 'description' && entry.result.type !== 'route') return false
  return currentForm.value?.kind === (entry.result.type === 'description' ? 'item' : 'report')
    && (entry.target === null || entry.target === route.path)
}

function recordCompletion(exchange: Exchange, entry: Entry, message: string) {
  entry.completed = true
  exchange.memory = (message + '\n' + exchange.memory).slice(0, 6000)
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
  popup.value = null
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

function reviseRoute() {
  assistant.mode = 'route'
  focusMessage()
}

function submitOnEnter(event: KeyboardEvent) {
  if (event.isComposing || event.shiftKey) return
  event.preventDefault()
  void send()
}
</script>

<template>
  <Transition name="assistant-sheet" appear>
  <aside v-show="assistant.open" id="assistant-panel" ref="panel" class="assistant-panel glass-surface glass-surface--raised"
    :class="{ 'assistant-full': full }" :style="{ '--assistant-viewport': viewportHeight + 'px' }"
    aria-label="寻物助手" tabindex="-1" @keydown.esc.prevent="escapePanel">
    <header class="assistant-heading">
      <div class="assistant-brand"><q-icon name="smart_toy" size="20px" /><h2>寻物助手</h2></div>
      <button type="button" class="assistant-icon-button" aria-label="新对话" title="新对话" :disabled="busy" @click="clearConversation">
        <q-icon name="add_comment" size="20px" />
      </button>
      <button type="button" class="assistant-icon-button assistant-expand" :aria-label="full ? '缩小' : '展开'" :title="full ? '缩小' : '展开'" @click="full = !full">
        <q-icon :name="full ? 'close_fullscreen' : 'open_in_full'" size="20px" />
      </button>
      <button type="button" class="assistant-icon-button" aria-label="收起" title="收起" @click="close"><q-icon name="expand_more" size="24px" /></button>
    </header>
    <div ref="history" class="assistant-history" role="log" aria-label="聊天记录" aria-live="polite">
      <div v-if="!exchanges.length && !pending" class="assistant-welcome">
        <p>告诉我你丢了什么，或想发布什么物品。</p>
        <div class="assistant-suggestions">
          <button type="button" class="assistant-suggestion" :disabled="busy" @click="draft = '帮我查找最近拾获的物品'; focusMessage()">
            <q-icon name="search" size="18px" /> 查找失物
          </button>
          <button type="button" class="assistant-suggestion" :disabled="busy" @click="draft = '我想登记寻物'; focusMessage()">
            <q-icon name="edit_note" size="18px" /> 登记寻物
          </button>
          <button type="button" class="assistant-suggestion" :disabled="busy" @click="draft = '我想发布一件拾获物'; focusMessage()">
            <q-icon name="add_a_photo" size="18px" /> 发布拾获物
          </button>
        </div>
      </div>
      <section v-for="exchange in exchanges" :key="exchange.id" class="chat-exchange">
        <div class="chat-user-row">
          <div class="chat-user-bubble">
            <span v-if="exchange.imageName" class="chat-attachment"><q-icon name="image" size="17px" />{{ exchange.imageName }}</span>
            <p>{{ exchange.input }}</p>
          </div>
          <span v-if="exchange.source" class="chat-page">{{ exchange.source }}</span>
        </div>
        <div class="chat-assistant-row">
          <span class="chat-avatar"><q-icon name="smart_toy" size="17px" /></span>
          <div class="chat-assistant-content">
            <AssistantMarkdown class="chat-answer" :text="exchange.answer" />
            <article v-for="entry in exchange.cards" :key="entry.id" class="assistant-result glass-surface">
              <p v-if="entry.superseded" role="status">已生成补充照片后的新版发布草稿。</p>
              <AssistantBusinessCard v-else-if="entry.result.type !== 'description' && entry.result.type !== 'route'"
                :result="entry.result" :initial-photo="entry.photo" :request-key="entry.id" @completed="recordCompletion(exchange, entry, $event)" />
              <template v-else>
              <h3 class="tool-result-heading"><q-icon :name="entry.result.type === 'description' ? 'photo_camera' : 'route'" size="18px" />{{ entry.result.type === 'description' ? '图片描述草稿' : '遗失路线分析' }}</h3>
              <textarea v-if="entry.result.type === 'description'" v-model="entry.result.description" aria-label="图片描述草稿" rows="4" maxlength="500" />
              <template v-else>
                <ol v-if="entry.result.draft.timeline.length" class="route-timeline">
                  <li v-for="(node, index) in entry.result.draft.timeline" :key="index">
                    <strong>{{ phaseLabel[node.phase] }}{{ node.placeText ? ' · ' + node.placeText : '' }}</strong>
                    <p class="muted">{{ node.evidence }}</p>
                    <time v-if="node.occurredAt" :datetime="node.occurredAt">{{ formatTime(node.occurredAt) }}</time>
                    <p v-if="node.area" class="muted">校园地标 · {{ node.area.label }}</p>
                  </li>
                </ol>
                <p v-else class="muted">暂未找到可以核对的行程节点。</p>
                <p v-if="entry.result.draft.question">{{ entry.result.draft.question }}</p>
                <button type="button" class="link-button" :disabled="busy" @click="reviseRoute">补充这段行程</button>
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
                ? '/items/new' : '/me/reports/new')">前往对应表单 <q-icon name="arrow_forward" size="16px" /></RouterLink>
              <p v-if="entry.applied" role="status">已填入表单，请核对后自行提交。</p>
              </template>
            </article>
          </div>
        </div>
      </section>
      <section v-if="pending" class="chat-exchange" :aria-busy="busy">
        <div class="chat-user-row"><div class="chat-user-bubble">
          <span v-if="pending.imageName" class="chat-attachment"><q-icon name="image" size="17px" />{{ pending.imageName }}</span>
          <p>{{ pending.input }}</p>
        </div></div>
        <div class="chat-assistant-row"><span class="chat-avatar"><q-icon name="smart_toy" size="17px" /></span>
          <div v-if="pendingAnswer" class="chat-assistant-content">
            <AssistantMarkdown class="chat-answer" :text="pendingAnswer" />
          </div>
          <div v-else class="chat-thinking"><span></span><span></span><span></span><span class="thinking-label">{{ runningTools ? '正在' + (toolStatus || '处理工具结果') : '正在思考' }}</span></div>
        </div>
      </section>
    </div>

    <p v-if="!account" class="assistant-login">
      <RouterLink class="button secondary" :to="{ name: 'login', query: { next: route.fullPath } }">登录后使用</RouterLink>
    </p>
    <form v-else class="assistant-composer" @submit.prevent="send">
      <div v-if="popup" class="skill-popup glass-surface glass-surface--raised" role="dialog" :aria-label="popupTitle">
        <div class="skill-popup-heading"><strong>{{ popupTitle }}</strong>
          <button type="button" class="assistant-icon-button" aria-label="关闭技能弹窗" @click="popup = null"><q-icon name="close" size="18px" /></button>
        </div>
        <template v-if="popup === 'skills'">
          <button v-for="skill in skills" :key="skill.id" type="button" class="skill-option" @click="selectSkill(skill.id)">
            <span class="skill-option-icon"><q-icon :name="skill.icon" size="22px" /></span>
            <span><strong>{{ skill.label }}</strong><small>{{ skill.detail }}</small></span><q-icon name="chevron_right" size="20px" />
          </button>
        </template>
        <template v-else-if="popup === 'describe' || popup === 'image'">
          <p>{{ popup === 'describe' ? '添加清晰的物品照片，生成公开外观描述。' : '添加物品照片，可用于描述、寻物登记或拾获发布。' }}</p>
          <button type="button" class="skill-option" @click="imageInput?.click()"><span class="skill-option-icon"><q-icon name="add_photo_alternate" size="22px" /></span><span><strong>选择物品照片</strong><small>JPEG、PNG 或 WebP，最大 5 MB</small></span></button>
          <button v-if="formImage" type="button" class="skill-option" @click="attach(formImage)"><span class="skill-option-icon"><q-icon name="image" size="22px" /></span><span><strong>使用发布表单照片</strong><small>{{ formImage.name }}</small></span></button>
        </template>
        <template v-else>
          <p>说说最后一次见到物品的时间、经过的地方，以及何时发现遗失。</p>
          <button type="button" class="skill-option" @click="focusMessage"><span class="skill-option-icon"><q-icon name="edit" size="22px" /></span><span><strong>输入行程</strong><small>继续补充之前的线索</small></span></button>
          <button type="button" class="skill-option" :disabled="recording || asking || !!audio" @click="startRecording"><span class="skill-option-icon"><q-icon name="mic" size="22px" /></span><span><strong>录音回忆行程</strong><small>语音转写后核对文字</small></span></button>
        </template>
      </div>
      <div class="chat-input-box glass-surface">
        <div class="assistant-source">
          <q-icon :name="following ? 'web' : 'visibility_off'" size="17px" />
          <span>{{ following ? '当前页面 · ' + pageSource : '已暂停页面跟随' }}</span>
          <button type="button" class="assistant-icon-button source-toggle" :aria-label="following ? '暂停页面跟随' : '恢复页面跟随'" :title="following ? '暂停页面跟随' : '恢复页面跟随'" @click="following = !following"><q-icon :name="following ? 'close' : 'refresh'" size="18px" /></button>
        </div>
        <div v-if="selectedSkill || image" class="input-attachments">
          <span v-if="selectedSkill" class="input-chip selected"><q-icon :name="selectedSkill.icon" size="16px" />{{ selectedSkill.label }}<button type="button" aria-label="取消所选技能" :disabled="busy" @click="clearSkill"><q-icon name="close" size="15px" /></button></span>
          <span v-if="image" class="input-chip"><q-icon name="image" size="16px" /><span class="file-name">{{ image.name }}</span><button type="button" aria-label="移除图片" :disabled="busy" @click="removeAttachment"><q-icon name="close" size="15px" /></button></span>
        </div>
        <div v-if="recording || asking || audio" class="recording-panel">
          <span v-if="asking" role="status">等待麦克风权限…</span>
          <template v-if="recording"><span role="status" class="recording-status"><span></span>录音中 {{ seconds }} / 60 秒</span><button type="button" class="link-button" @click="recorder.stop()">停止</button></template>
          <template v-if="audio"><audio :src="audioUrl" controls aria-label="待确认录音"/><button type="button" class="link-button" :disabled="busy" @click="transcribe">确认转写</button></template>
          <button type="button" class="assistant-icon-button" :disabled="busy" aria-label="取消录音" @click="recorder.cancel()"><q-icon name="close" size="18px" /></button>
        </div>
        <textarea ref="messageInput" v-model="draft" rows="1" maxlength="3000" :disabled="busy" aria-label="聊天消息"
          :placeholder="selectedSkill?.id === 'route' ? '描述或补充你的行程…' : '找失物、登记寻物或发布拾获物…'" @keydown.enter="submitOnEnter" />
        <div class="composer-actions">
          <button type="button" class="assistant-icon-button" aria-label="选择技能" title="选择技能" :aria-expanded="!!popup" :disabled="busy" @click="popup = popup ? null : 'skills'"><q-icon name="add" size="24px" /></button>
          <button type="button" class="assistant-icon-button" aria-label="添加图片" title="添加图片" :aria-expanded="popup === 'image'" :disabled="busy" @click="popup = popup === 'image' ? null : 'image'"><q-icon name="add_photo_alternate" size="22px" /></button>
          <span class="auto-label">{{ selectedSkill ? '技能' : '自动' }}</span>
          <button type="button" class="assistant-icon-button voice-button" aria-label="语音输入" title="语音输入" :disabled="busy || recording || asking || !!audio" @click="startRecording"><q-icon name="mic_none" size="22px" /></button>
          <button v-if="busy" type="button" class="send-button" aria-label="停止处理" title="停止处理" @click="stopReply"><q-icon name="stop" size="21px" /></button>
          <button v-else type="submit" class="send-button" :disabled="!canSend" aria-label="发送" title="发送"><q-icon name="arrow_upward" size="22px" /></button>
        </div>
      </div>
      <input ref="imageInput" type="file" accept="image/jpeg,image/png,image/webp" hidden @change="attach(($event.target as HTMLInputElement).files?.[0])" />
      <label class="assistant-consent"><input v-model="consent" type="checkbox" :disabled="busy" />同意将本次材料、近期对话和必要的工具查询结果提供给模型</label>
      <p v-if="failure || recordingError" role="status" class="assistant-notice">{{ failure || recordingError }}</p>
    </form>
  </aside>
  </Transition>
</template>

<style scoped>
.assistant-panel {
  display: flex; flex-direction: column; min-width: 0; overflow: hidden;
  border: 0; --glass-radius: 26px; border-radius: var(--glass-radius);
  color: var(--ink);
  background: transparent;
  --glass-surface-gradient: linear-gradient(135deg, rgb(255 255 255 / 90%), rgb(255 255 255 / 76%));
}
.assistant-sheet-enter-active { transition: opacity 240ms cubic-bezier(.22, .72, .24, 1), transform 240ms cubic-bezier(.22, .72, .24, 1); }
.assistant-sheet-enter-from { opacity: 0; transform: translateX(12px); }
.assistant-heading { flex: none; display: flex; align-items: center; gap: 2px; padding: 6px 12px; border-bottom: 1px solid rgb(29 29 31 / 8%); color: var(--ink); }
.assistant-brand { display: flex; align-items: center; gap: 9px; flex: 1; min-width: 0; }
.assistant-brand h2 { margin: 0; font-size: 16px; font-weight: 600; white-space: nowrap; }
.assistant-brand > .q-icon { color: var(--primary); }
.chat-avatar { display: grid; place-items: center; flex: none; color: var(--primary); background: var(--accent); }
.assistant-icon-button { flex: none; display: grid; place-items: center; height: 36px; width: 36px; border: 0; border-radius: 50%; background: transparent; color: var(--muted); padding: 0; }
.assistant-icon-button:hover:not(:disabled) { color: var(--primary); background: var(--accent); }
.assistant-history { flex: 1; min-height: 0; overflow-y: auto; overscroll-behavior: contain; padding: 18px 15px; scrollbar-width: thin; }
.assistant-welcome { min-height: 100%; display: flex; flex-direction: column; justify-content: flex-end; align-items: flex-start; gap: 8px; }
.assistant-welcome p { margin: 0; font-size: 14px; color: var(--muted); line-height: 1.5; }
.assistant-suggestions { display: flex; flex-wrap: wrap; gap: 6px; }
.assistant-suggestion { display: flex; align-items: center; gap: 5px; min-height: 40px; max-width: 100%; padding: 6px 10px; border: 1px solid var(--border); border-radius: 16px; color: var(--ink); background: rgb(255 255 255 / 55%); font-size: 13px; text-align: left; }
.assistant-suggestion .q-icon:first-child { color: var(--primary); }
.assistant-suggestion span + .q-icon { color: var(--muted); }
.assistant-suggestion:hover:not(:disabled) { border-color: var(--primary); background: var(--accent); }
.chat-exchange { display: grid; gap: 15px; margin-bottom: 24px; }
.chat-user-row { display: flex; flex-direction: column; align-items: flex-end; gap: 5px; }
.chat-user-bubble { display: grid; gap: 7px; max-width: 86%; padding: 10px 13px; background: var(--accent); color: var(--on-accent); border-radius: 17px 17px 4px 17px; white-space: pre-wrap; overflow-wrap: anywhere; font-size: 14px; line-height: 1.65; }
.chat-attachment { display: flex; gap: 5px; align-items: center; font-size: 12px; opacity: .8; overflow-wrap: anywhere; }
.chat-page { font-size: 11px; color: var(--muted); max-width: 85%; overflow-wrap: anywhere; }
.chat-assistant-row { display: flex; align-items: flex-start; gap: 8px; }
.chat-avatar { width: 28px; height: 28px; border-radius: 10px; }
.chat-assistant-content { min-width: 0; flex: 1; display: grid; gap: 9px; }
.chat-answer { padding: 10px 12px; border-radius: 4px 16px 16px 16px; background: rgb(255 255 255 / 86%); color: var(--ink); font-size: 15px; line-height: 1.75; overflow-wrap: anywhere; overflow-x: auto; }
.chat-answer :deep(> * + *) { margin-top: 8px; }
.chat-answer :deep(:is(h1, h2, h3, h4, h5, h6)) { margin-bottom: 4px; font-size: 1em; line-height: 1.5; font-weight: 750; }
.chat-answer :deep(:is(h1, h2)) { font-size: 1.15em; }
.chat-answer :deep(:is(ol, ul)) { margin-bottom: 0; padding-inline-start: 20px; }
.chat-answer :deep(a) { color: var(--primary); text-decoration: underline; }
.chat-answer :deep(blockquote) { margin: 8px 0 0; padding-inline-start: 10px; border-inline-start: 3px solid var(--border); color: var(--muted); }
.chat-answer :deep(pre) { overflow-x: auto; padding: 8px; border-radius: 8px; background: var(--canvas); }
.chat-answer :deep(p code), .chat-answer :deep(li code) { padding: 1px 4px; border-radius: 4px; background: var(--canvas); }
.chat-answer :deep(table) { border-collapse: collapse; }
.chat-answer :deep(:is(th, td)) { border: 1px solid var(--border); padding: 4px 8px; }
.chat-thinking { display: flex; align-items: center; gap: 5px; min-height: 34px; padding: 6px 11px; border-radius: 4px 14px 14px 14px; background: var(--canvas); }
.chat-thinking > span:not(.thinking-label) { width: 5px; height: 5px; border-radius: 50%; background: var(--primary); animation: assistant-pulse 1s ease-in-out infinite alternate; }
.chat-thinking > span:nth-child(2) { animation-delay: .2s; }
.chat-thinking > span:nth-child(3) { animation-delay: .4s; }
.thinking-label { color: var(--muted); font-size: 12px; margin-left: 4px; }
@keyframes assistant-pulse { from { opacity: .25; transform: translateY(1px); } to { opacity: 1; transform: translateY(-2px); } }
.assistant-result { display: grid; gap: 10px; padding: 12px; border: 0; --glass-radius: 18px; border-radius: var(--glass-radius); background: transparent; color: var(--ink); overflow-wrap: anywhere; font-size: 14px; }
.tool-result-heading { display: flex; align-items: center; gap: 6px; margin: 0; font-size: 14px; line-height: 1.4; font-weight: 700; color: var(--primary); }
.assistant-result textarea { box-sizing: border-box; width: 100%; min-width: 0; resize: vertical; border: 1px solid var(--border); border-radius: 9px; padding: 9px; font: inherit; color: var(--ink); background: var(--canvas); }
.assistant-result .button { min-height: 36px; padding: 7px 10px; font-size: 13px; justify-self: start; }
.route-timeline { margin: 0; padding-left: 18px; display: grid; gap: 9px; }
.route-timeline li::marker { color: var(--primary); }
.assistant-composer { flex: 0 1 auto; display: flex; flex-direction: column; gap: 7px; padding: 0 12px 10px; min-width: 0; min-height: 0; }
.assistant-composer > :not(.skill-popup) { flex: none; }
.chat-input-box { min-width: 0; display: grid; gap: 4px; padding: 6px 10px 7px; background: transparent; border: 1px solid var(--border); --glass-radius: 22px; border-radius: var(--glass-radius); }
.chat-input-box:focus-within { border-color: var(--primary); }
.assistant-source { min-width: 0; display: flex; align-items: center; gap: 6px; font-size: 12px; color: var(--muted); padding: 0 2px 2px; }
.assistant-source > span { flex: 1; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.source-toggle { width: 28px; height: 28px; }
.chat-input-box textarea { box-sizing: border-box; width: 100%; min-height: 39px; max-height: 102px; field-sizing: content; overflow-y: auto; border: none; outline: none; resize: none; padding: 7px 5px; font-family: inherit; font-size: 14px; line-height: 1.5; color: var(--ink); background: transparent; }
.chat-input-box textarea:focus-visible { outline: 0; }
.chat-input-box textarea::placeholder { color: var(--muted); opacity: .85; }
.composer-actions { display: flex; align-items: center; gap: 3px; }
.auto-label { flex: 1; text-align: right; font-size: 12px; color: var(--muted); padding-right: 4px; }
.send-button { flex: none; width: 36px; height: 36px; border-radius: 50%; display: grid; place-items: center; padding: 0; border: 0; background: var(--assistant-gradient); color: #fff; }
.send-button:disabled { background: var(--border); color: var(--muted); opacity: .85; }
.input-attachments { display: flex; flex-wrap: wrap; gap: 5px; padding: 2px 2px; }
.input-chip { display: flex; align-items: center; gap: 4px; min-width: 0; max-width: 100%; background: var(--canvas); color: var(--muted); padding: 4px 6px; border-radius: 8px; font-size: 11px; }
.input-chip.selected { color: var(--primary); background: var(--accent); }
.input-chip button { border: 0; background: transparent; color: inherit; padding: 2px; display: grid; place-items: center; }
.file-name { min-width: 0; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.recording-panel { display: flex; align-items: center; flex-wrap: wrap; gap: 7px; padding: 5px; border-radius: 10px; background: var(--canvas); font-size: 12px; }
.recording-panel audio { width: 100%; min-width: 0; height: 34px; }
.recording-status { display: flex; gap: 5px; align-items: center; color: var(--ink); }
.recording-status span { width: 7px; height: 7px; border-radius: 50%; background: #d83c3c; }
.assistant-consent { display: flex; align-items: center; gap: 5px; min-height: 25px; font-size: 11px; color: var(--muted); cursor: pointer; }
.assistant-consent input { width: 14px; height: 14px; accent-color: var(--primary); flex: none; }
.assistant-notice { padding: 6px 9px; border-radius: 8px; background: var(--surface); color: var(--muted); font-size: 12px; line-height: 1.5; }
.assistant-login { flex: none; padding: 8px 14px 16px; }
.assistant-login .button { width: 100%; }
.skill-popup { flex: 0 1 auto; min-height: 0; display: grid; gap: 5px; max-height: min(275px, 45dvh); overflow: auto; border: 1px solid var(--border); --glass-radius: 18px; border-radius: var(--glass-radius); padding: 9px; background: linear-gradient(135deg, #f4f7fc, #edf5f7); }
.skill-popup { animation: skill-popup-in 180ms cubic-bezier(.22, .72, .24, 1) both; }
@keyframes skill-popup-in { from { opacity: 0; transform: translateY(8px); } to { opacity: 1; transform: translateY(0); } }
.skill-popup-heading { display: flex; align-items: center; justify-content: space-between; gap: 6px; padding: 0 5px; font-size: 13px; }
.skill-popup-heading .assistant-icon-button { width: 28px; height: 28px; }
.skill-popup > p { padding: 0 5px 4px; font-size: 12px; color: var(--muted); line-height: 1.5; }
.skill-option { display: flex; align-items: center; gap: 9px; width: 100%; min-width: 0; border: 0; border-radius: 10px; padding: 9px 7px; background: transparent; color: var(--ink); text-align: left; }
.skill-option:hover { background: var(--canvas); }
.skill-option-icon { flex: none; display: grid; place-items: center; width: 36px; height: 36px; border-radius: 10px; background: var(--accent); color: var(--primary); }
.skill-option > span:nth-child(2) { display: grid; gap: 3px; flex: 1; min-width: 0; }
.skill-option strong { font-size: 13px; font-weight: 650; }
.skill-option small { font-size: 11px; color: var(--muted); overflow-wrap: anywhere; }
.assistant-times { display: grid; gap: 8px; }
.assistant-times input, .assistant-result select { min-width: 0; width: 100%; }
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
  .assistant-panel { position: sticky; top: 73px; height: min(820px, calc(100dvh - 150px)); margin: 14px 14px 0 0; width: 418px; }
  .assistant-expand { display: none; }
}
@media (max-width: 1149px) {
  .assistant-panel {
    position: fixed;
    inset: auto 8px calc(var(--nav-height) + env(safe-area-inset-bottom, 0px)) 8px;
    z-index: 4;
    height: min(60dvh, calc(var(--assistant-viewport) - var(--nav-height) - 8px));
    border-radius: 26px;
    transition: height 220ms cubic-bezier(.22, .72, .24, 1);
  }
  .assistant-sheet-enter-active, .assistant-sheet-leave-active { transition: opacity 240ms cubic-bezier(.22, .72, .24, 1), transform 240ms cubic-bezier(.22, .72, .24, 1); }
  .assistant-sheet-leave-active { pointer-events: none; }
  .assistant-sheet-enter-from, .assistant-sheet-leave-to { opacity: 0; transform: translateY(18px); }
  .assistant-panel.assistant-full {
    top: auto;
    border-radius: 0;
    height: min(calc(100dvh - var(--nav-height) - env(safe-area-inset-bottom)), calc(var(--assistant-viewport) - var(--nav-height) - env(safe-area-inset-bottom)));
  }
}
@media (prefers-reduced-motion: reduce) {
  .assistant-panel, .assistant-sheet-enter-active, .assistant-sheet-leave-active { transition: none; }
  .skill-popup { animation: none; }
}
</style>
