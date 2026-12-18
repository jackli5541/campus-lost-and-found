<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '../stores/auth'
import { errorMessage } from '../services/api'
import { identityApi } from '../services/identity'
import SocialAvatar from '../components/SocialAvatar.vue'

const router = useRouter()
const auth = useAuthStore()
const nickname = ref('')
const saving = ref(false)
const uploadingAvatar = ref(false)
const signingOut = ref(false)
const profileError = ref('')
const signOutError = ref('')
const saved = ref(false)
const avatarFile = ref<File>()
const avatarInput = ref<HTMLInputElement>()
const avatarPreview = ref<string>()
const avatarPerson = computed(() => auth.profile && ({
  ...auth.profile,
  avatarUrl: avatarPreview.value ?? auth.profile.avatarUrl,
}))

function clearAvatar() {
  if (avatarPreview.value) URL.revokeObjectURL(avatarPreview.value)
  avatarPreview.value = undefined
  avatarFile.value = undefined
  if (avatarInput.value) avatarInput.value.value = ''
}

function chooseAvatar(event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file) return
  saved.value = false
  profileError.value = ''
  if (!['image/jpeg', 'image/png', 'image/webp'].includes(file.type)) {
    profileError.value = '请选择 JPEG、PNG 或 WebP 图片'
    if (avatarInput.value) avatarInput.value.value = ''
    return
  }
  if (file.size > 5 * 1024 * 1024) {
    profileError.value = '头像大小不能超过 5 MB'
    if (avatarInput.value) avatarInput.value.value = ''
    return
  }
  clearAvatar()
  avatarFile.value = file
  avatarPreview.value = URL.createObjectURL(file)
}
onBeforeUnmount(clearAvatar)
const privateSections = [
  { path: '/me/items', label: '我的发布', icon: 'inventory_2' },
  { path: '/me/comments', label: '我的评论', icon: 'chat_bubble_outline' },
  { path: '/me/conversations', label: '我的留言', icon: 'forum' },
  { path: '/me/reports', label: '我的寻物登记', icon: 'search' },
  { path: '/me/claims', label: '我的认领', icon: 'handshake' },
]

watch(() => auth.profile, (profile) => { nickname.value = profile?.nickname ?? '' }, { immediate: true })

async function saveProfile() {
  if (saving.value || signingOut.value) return
  const value = nickname.value.trim()
  saved.value = false
  profileError.value = ''
  if (!value || [...value].length > 20) {
    profileError.value = '昵称须为 1～20 个字符'
    return
  }
  saving.value = true
  try {
    const avatar = avatarFile.value
    uploadingAvatar.value = !!avatar
    const upload = avatar ? await auth.withSession(csrf => identityApi.uploadAvatar(avatar, csrf)) : undefined
    uploadingAvatar.value = false
    await auth.updateProfile({
      nickname: value === auth.profile?.nickname ? undefined : value,
      avatarMediaId: upload?.assetId,
    })
    clearAvatar()
    saved.value = true
  } catch (error) {
    profileError.value = errorMessage(error)
  } finally {
    uploadingAvatar.value = false
    saving.value = false
  }
}

async function logout() {
  if (signingOut.value || saving.value) return
  signingOut.value = true
  signOutError.value = ''
  try {
    await auth.logout()
    await router.replace({ name: 'items' })
  } catch (error) {
    signOutError.value = errorMessage(error)
  } finally {
    signingOut.value = false
  }
}
</script>

<template>
  <section v-if="auth.profile" class="profile-shell">
    <h1>个人信息</h1>
    <q-card flat bordered class="profile-card glass-surface">
      <div class="profile-summary">
        <input id="profile-avatar" ref="avatarInput" hidden type="file" accept="image/jpeg,image/png,image/webp"
          :disabled="saving || signingOut" @change="chooseAvatar" />
        <q-btn round unelevated class="avatar-trigger" aria-label="更换头像" type="button"
          :disabled="saving || signingOut" @click="avatarInput?.click()">
          <SocialAvatar v-if="avatarPerson" :person="avatarPerson" size="72px" />
          <q-avatar size="24px" color="primary" text-color="white" icon="photo_camera" class="avatar-edit" />
        </q-btn>
        <div class="profile-identity">
          <h2>{{ auth.profile.nickname }}</h2>
          <p>{{ auth.profile.email }}</p>
          <p class="avatar-hint">{{ avatarFile ? '头像已选择，保存后生效' : '点击头像更换图片' }}</p>
          <q-btn v-if="avatarFile" flat color="primary" label="取消更换" :disable="saving || signingOut"
            type="button" @click="clearAvatar(); profileError = ''" />
        </div>
      </div>
      <q-form class="profile-form" novalidate @submit.prevent="saveProfile">
        <q-input id="profile-nickname" v-model="nickname" outlined label="昵称" autocomplete="nickname" required
          :disable="saving || signingOut"
          @update:model-value="saved = false; profileError = ''" />
        <q-btn unelevated color="primary" type="submit" :label="uploadingAvatar ? '正在上传头像…' : saving ? '保存中…' : '保存资料'"
          :disabled="saving || signingOut || (!avatarFile && nickname.trim() === auth.profile.nickname)" />
        <q-banner v-if="profileError" dense class="error-banner" role="alert">{{ profileError }}</q-banner>
        <span v-if="saved" class="saved-note" role="status">资料已保存</span>
      </q-form>
    </q-card>
    <q-list bordered separator class="card profile-links glass-surface">
      <q-item v-for="section in privateSections" :key="section.path" clickable role="link" :to="section.path">
        <q-item-section avatar><q-icon :name="section.icon" color="primary" size="21px" /></q-item-section>
        <q-item-section>{{ section.label }}</q-item-section>
        <q-item-section side><q-icon name="chevron_right" size="22px" /></q-item-section>
      </q-item>
      <q-item clickable role="button" :disable="signingOut || saving" @click="logout">
        <q-item-section avatar><q-icon name="logout" color="negative" size="21px" /></q-item-section>
        <q-item-section class="danger-text">{{ signingOut ? '退出中…' : '退出登录' }}</q-item-section>
      </q-item>
    </q-list>
    <q-banner v-if="signOutError" dense class="error-banner" role="alert">{{ signOutError }}</q-banner>
  </section>
</template>
