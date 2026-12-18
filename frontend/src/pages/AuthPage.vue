<script setup lang="ts">
import PageBack from '../components/PageBack.vue'
import { nextTick, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError, errorMessage } from '../services/api'
import { identityApi } from '../services/identity'
import { useAuthStore } from '../stores/auth'

const props = defineProps<{ mode: 'login' | 'register' }>()
const registering = props.mode === 'register'
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const nickname = ref('')
const email = ref('')
const password = ref('')
const confirmPassword = ref('')
const showPassword = ref(false)
const busy = ref(false)
const feedback = ref('')
const registrationNotice = route.query.registered === '1' && !registering
const fieldErrors = ref<Record<string, string>>({})
const form = ref<HTMLFormElement>()

onMounted(() => {
  if (!registering) identityApi.prepareLogin()
  form.value?.querySelector<HTMLInputElement>('input[data-first]')?.focus()
})

async function submit() {
  if (busy.value) return
  fieldErrors.value = {}
  feedback.value = ''
  const address = email.value.trim()
  const name = nickname.value.trim()
  if (address.length > 254 || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(address)) {
    fieldErrors.value.email = '请输入有效邮箱'
  }
  if ([...password.value].length < 8 || [...password.value].length > 64) {
    fieldErrors.value.password = '密码须为 8～64 个字符'
  }
  if (registering) {
    if (!name || [...name].length > 20) fieldErrors.value.nickname = '昵称须为 1～20 个字符'
    if (confirmPassword.value !== password.value) fieldErrors.value.confirm = '两次输入的密码不一致'
  }
  if (Object.keys(fieldErrors.value).length) {
    await nextTick()
    form.value?.querySelector<HTMLInputElement>('input[aria-invalid="true"]')?.focus()
    return
  }

  busy.value = true
  try {
    if (registering) {
      await identityApi.register(address, password.value, name)
      await router.replace({ name: 'login', query: { registered: '1', next: route.query.next } })
    } else {
      await auth.login(address, password.value)
      const target = route.query.next
      if (typeof target === 'string' && target.startsWith('/') && !target.startsWith('//')
          && (router.resolve(target).meta.private || router.resolve(target).name === 'item-detail')) {
        if (router.options.history.state.back === router.resolve(target).fullPath) {
          router.back()
        } else {
          await router.replace(target)
        }
      } else {
        await router.replace({ name: 'items' })
      }
    }
    password.value = ''
    confirmPassword.value = ''
  } catch (error) {
    if (error instanceof ApiError && error.code === 'EMAIL_ALREADY_REGISTERED') {
      fieldErrors.value.email = error.message
    } else {
      feedback.value = errorMessage(error)
    }
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section class="auth-shell">
    <q-card flat class="auth-intro glass-surface">
      <PageBack fallback="/items" />
      <img class="auth-school-logo" src="/branding/wzu-logo.png" alt="温州大学 WENZHOU UNIVERSITY" width="150" height="52" />
      <h1>{{ registering ? '创建账号' : '登录校园失物招领' }}</h1>
      <p>{{ registering ? '注册后即可发布拾获物、留言和认领。' : '登录后即可管理发布、查看留言与认领进度。' }}</p>
    </q-card>
    <form ref="form" class="card auth-form glass-surface" novalidate @submit.prevent="submit">
      <q-banner v-if="registrationNotice" dense class="notice" role="status">注册成功，请使用刚注册的邮箱登录。</q-banner>
      <q-banner v-if="feedback" dense class="error-banner" role="alert">{{ feedback }}</q-banner>
      <q-input v-if="registering" v-model="nickname" outlined label="昵称" name="nickname" autocomplete="nickname"
        data-first required :aria-invalid="!!fieldErrors.nickname" :error="!!fieldErrors.nickname"
        :error-message="fieldErrors.nickname" />
      <q-input v-model="email" outlined label="邮箱" name="email" type="email" inputmode="email" autocomplete="username"
        required autocapitalize="none" :data-first="!registering || undefined" :aria-invalid="!!fieldErrors.email"
        :error="!!fieldErrors.email" :error-message="fieldErrors.email" />
      <q-input v-model="password" outlined label="密码" name="password" :type="showPassword ? 'text' : 'password'"
        :autocomplete="registering ? 'new-password' : 'current-password'" required
        :aria-invalid="!!fieldErrors.password" :error="!!fieldErrors.password" :error-message="fieldErrors.password">
        <template #append>
          <q-btn flat round type="button" :icon="showPassword ? 'visibility_off' : 'visibility'"
            :aria-label="showPassword ? '隐藏密码' : '显示密码'" :aria-pressed="showPassword" @click="showPassword = !showPassword" />
        </template>
      </q-input>
      <q-input v-if="registering" v-model="confirmPassword" outlined label="确认密码" name="confirm-password"
        :type="showPassword ? 'text' : 'password'" autocomplete="new-password" required :aria-invalid="!!fieldErrors.confirm"
        :error="!!fieldErrors.confirm" :error-message="fieldErrors.confirm" />
      <q-btn unelevated color="primary" type="submit" :disabled="busy"
        :label="busy ? '提交中…' : registering ? '注册' : '登录'" :icon-right="busy ? undefined : 'arrow_forward'" />
      <p class="auth-switch">
        {{ registering ? '已有账号？' : '还没有账号？' }}
        <q-btn flat color="primary" :label="registering ? '去登录' : '立即注册'"
          :to="{ name: registering ? 'login' : 'register', query: { next: route.query.next } }" />
      </p>
    </form>
  </section>
</template>
