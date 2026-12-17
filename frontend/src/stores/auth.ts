import { defineStore } from 'pinia'
import { computed, onScopeDispose, ref, shallowRef } from 'vue'
import { ApiError, errorMessage } from '../services/api'
import { identityApi, type Session } from '../services/identity'

export const useAuthStore = defineStore('auth', () => {
  const status = ref<'unknown' | 'guest' | 'user' | 'unavailable'>('unknown')
  const session = shallowRef<Session>()
  const restoreError = ref('')
  const profile = computed(() => session.value?.profile)
  const expiresAt = computed(() => session.value?.expiresAt)
  let revision = 0
  let pendingRestore: Promise<void> | undefined
  let expiryTimer: ReturnType<typeof setTimeout> | undefined
  const authChannel = typeof BroadcastChannel === 'function' ? new BroadcastChannel('campus-auth') : undefined

  authChannel?.addEventListener('message', async () => {
    revision++
    clearTimeout(expiryTimer)
    session.value = undefined
    status.value = 'unknown'
    await pendingRestore
    await restore()
  })
  onScopeDispose(() => {
    clearTimeout(expiryTimer)
    authChannel?.close()
  })

  function setSession(value?: Session) {
    revision++
    clearTimeout(expiryTimer)
    session.value = value
    restoreError.value = ''
    status.value = value ? 'user' : 'guest'
    if (value) {
      expiryTimer = setTimeout(() => setSession(), Math.max(0, Date.parse(value.expiresAt) - Date.now()))
    }
  }

  function restore(): Promise<void> {
    if (pendingRestore) return pendingRestore
    const started = revision
    status.value = 'unknown'
    restoreError.value = ''
    pendingRestore = identityApi.me().then((value) => {
      if (revision === started) setSession(value)
    }).catch((error: unknown) => {
      if (revision !== started) return
      if (error instanceof ApiError && error.status === 401) {
        setSession()
      } else {
        session.value = undefined
        status.value = 'unavailable'
        restoreError.value = errorMessage(error)
      }
    }).finally(() => { pendingRestore = undefined })
    return pendingRestore
  }

  async function login(email: string, password: string) {
    setSession(await identityApi.login(email, password))
    authChannel?.postMessage('session-changed')
  }

  async function updateProfile(fields: { nickname?: string; avatarMediaId?: string }) {
    const previous = session.value
    if (!previous) throw new ApiError(401, 'AUTH_REQUIRED', '请先登录')
    const started = revision
    try {
      const updated = await identityApi.updateProfile(fields, previous.csrfToken)
      if (started === revision) {
        session.value = { ...previous, profile: updated }
        authChannel?.postMessage('session-changed')
      }
    } catch (error) {
      if (started === revision && error instanceof ApiError && error.status === 401) setSession()
      throw error
    }
  }

  async function withSession<T>(operation: (csrf: string) => Promise<T>): Promise<T> {
    const previous = session.value
    if (status.value !== 'user' || !previous) throw new ApiError(401, 'AUTH_REQUIRED', '请先登录')
    const started = revision
    try {
      const result = await operation(previous.csrfToken)
      if (revision !== started) throw new ApiError(401, 'SESSION_CHANGED', '登录状态已变更')
      return result
    } catch (error) {
      if (revision === started && error instanceof ApiError && error.status === 401) setSession()
      throw error
    }
  }

  async function logout() {
    const previous = session.value
    if (!previous) return
    const started = revision
    try {
      await identityApi.logout(previous.csrfToken)
    } catch (error) {
      if (!(error instanceof ApiError && error.status === 401)) throw error
    }
    if (started === revision) setSession()
    authChannel?.postMessage('session-changed')
  }

  return { status, profile, expiresAt, restoreError, restore, login, updateProfile, logout, withSession }
})
