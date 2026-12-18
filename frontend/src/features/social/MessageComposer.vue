<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { ApiError, errorMessage } from '../../services/api'
import { socialApi, type Message } from '../../services/social'
import { useAuthStore } from '../../stores/auth'
import { useMessageOutbox, type PendingMessage } from '../../stores/messageOutbox'

const props = defineProps<{
  conversationId: string
  confirmedMessageIds: string[]
  initialDraft?: string
}>()
const emit = defineEmits<{ sent: [message: Message] }>()
const auth = useAuthStore()
const outbox = useMessageOutbox()
const draft = ref(props.initialDraft || '')
const image = ref<File>()
const imageInput = ref<HTMLInputElement>()
const imagePreview = ref('')
const preparing = ref(false)
const failure = ref('')
const pending = computed(() => outbox.messages.get(props.conversationId))
const locked = computed(() => preparing.value || !!pending.value)
let active = true
let submittedId: string | undefined

watch(() => props.confirmedMessageIds, (ids) => {
  if (submittedId && ids.includes(submittedId)) {
    draft.value = ''
    removeImage()
    submittedId = undefined
  }
})

function removeImage() {
  if (imagePreview.value) {
    URL.revokeObjectURL(imagePreview.value)
  }
  imagePreview.value = ''
  image.value = undefined
  if (imageInput.value) {
    imageInput.value.value = ''
  }
}

function selectImage(event: Event) {
  const input = event.currentTarget as HTMLInputElement
  const file = input.files?.[0]
  removeImage()
  failure.value = ''
  if (!file) {
    return
  }
  if (file.size > 5 * 1024 * 1024) {
    failure.value = '图片大小不能超过 5 MB'
    return
  }
  image.value = file
  imagePreview.value = URL.createObjectURL(file)
}

async function sendMessage(message: PendingMessage) {
  const conversationId = props.conversationId
  submittedId = message.input.clientMsgId
  const attempt: PendingMessage = { ...message, state: 'sending' }
  outbox.messages.set(conversationId, attempt)
  const current = outbox.messages.get(conversationId)
  failure.value = ''
  try {
    const saved = await auth.withSession(csrf => socialApi.send(conversationId, attempt.input, csrf))
    if (outbox.messages.get(conversationId) === current) {
      outbox.messages.delete(conversationId)
    }
    if (active) {
      draft.value = ''
      removeImage()
      emit('sent', saved)
    }
  } catch (error) {
    if (outbox.messages.get(conversationId) !== current) {
      return
    }
    if (error instanceof ApiError && error.status >= 400 && error.status < 500) {
      outbox.messages.delete(conversationId)
      failure.value = errorMessage(error)
    } else {
      outbox.messages.set(conversationId, { ...attempt, state: 'uncertain' })
    }
  }
}

async function submit() {
  if (locked.value) {
    return
  }
  const body = draft.value.trim()
  const file = image.value
  failure.value = ''
  if ((!body && !file) || [...body].length > 1000) {
    failure.value = '请填写 1～1000 个字符的留言或添加一张图片'
    return
  }
  preparing.value = true
  try {
    const upload = file ? await auth.withSession(csrf => socialApi.uploadImage(file, csrf)) : undefined
    if (active) {
      await sendMessage({
        input: { clientMsgId: crypto.randomUUID(), body: body || null, imageMediaId: upload?.assetId ?? null },
        previewUrl: upload?.previewUrl ?? null,
        state: 'sending',
      })
    }
  } catch (error) {
    failure.value = errorMessage(error)
  } finally {
    preparing.value = false
  }
}

function retry() {
  if (pending.value?.state === 'uncertain') {
    void sendMessage(pending.value)
  }
}

onUnmounted(() => {
  active = false
  removeImage()
})
</script>

<template>
  <q-card v-if="pending" flat bordered class="social-panel glass-surface" aria-label="待确认留言">
    <p v-if="pending.input.body" class="social-body">{{ pending.input.body }}</p>
    <q-img v-if="pending.previewUrl" class="composer-preview" :src="pending.previewUrl" alt="待发送的图片" />
    <p class="muted" role="status">{{ pending.state === 'sending' ? '正在发送留言…' : '发送结果待确认' }}</p>
    <q-btn v-if="pending.state === 'uncertain'" outline color="primary" label="重试这条留言" @click="retry" />
  </q-card>

  <q-form v-show="!pending" class="card composer-form glass-surface glass-surface--raised" @submit.prevent="submit">
    <div v-if="imagePreview" class="social-actions">
      <q-img class="composer-preview" :src="imagePreview" alt="待发送的图片预览" fit="contain" />
      <q-btn flat color="primary" :disabled="locked" label="移除图片" @click="removeImage" />
    </div>
    <q-banner v-if="failure" dense class="error-banner" role="alert">{{ failure }}</q-banner>
    <div class="composer-row">
      <input ref="imageInput" hidden type="file" accept="image/jpeg,image/png,image/webp" :disabled="locked" @change="selectImage" />
      <q-btn flat round color="primary" icon="add_photo_alternate" aria-label="附加图片" :disabled="locked" @click="imageInput?.click()" />
      <q-input v-model="draft" outlined dense type="textarea" rows="2" aria-label="留言内容" placeholder="写下留言…" :disable="locked" />
      <q-btn unelevated color="primary" type="submit" :disabled="locked" icon="send" aria-label="发送留言" />
    </div>
    <p v-if="preparing && !pending" class="muted" role="status">{{ image ? '正在处理并上传图片…' : '正在准备留言…' }}</p>
  </q-form>
</template>

<style scoped>
.composer-form { display: grid; gap: 8px; padding: 8px; background: transparent; --glass-radius: 24px; }
.composer-row { display: grid; grid-template-columns: auto minmax(0, 1fr) auto; align-items: end; gap: 4px; }
.composer-row .q-field { min-width: 0; }
.composer-row .q-btn { padding-inline: 10px; }
.composer-preview { width: min(100%, 140px); max-height: 112px; border-radius: 8px; }
</style>
