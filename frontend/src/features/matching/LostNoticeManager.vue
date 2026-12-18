<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { errorMessage } from '../../services/api'
import { matchingApi, type LostReport } from '../../services/matching'
import { lostDate, noticeApi, type OwnerNotice } from '../../services/notices'
import { useAuthStore } from '../../stores/auth'

const props = defineProps<{
  reportId: string
  report?: LostReport
  expanded?: boolean
  initialTitle?: string
  initialDescription?: string
}>()
const emit = defineEmits<{ published: [id: string] }>()
const auth = useAuthStore()
const ownReport = ref<LostReport>()
const report = computed(() => props.report || ownReport.value)
const notice = ref<OwnerNotice | null>(null)
const loading = ref(true)
const saving = ref(false)
const error = ref('')
const loaded = ref(false)
const expanded = ref(!!props.expanded)
const title = ref(props.initialTitle || '')
const description = ref(props.initialDescription || '')
const canPublish = computed(() => report.value?.status === 'OPEN')
const date = (value: string | null) => value ? new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit' }).format(new Date(value)) : null
const dateLabel = computed(() => report.value ? lostDate(date(report.value.lostStartAt), date(report.value.lostEndAt)) : '')

async function load() {
  loading.value = true; error.value = ''
  try {
    const [state, detail] = await auth.withSession(() => Promise.all([
      noticeApi.manage(props.reportId), props.report ? Promise.resolve(undefined) : matchingApi.report(props.reportId),
    ]))
    ownReport.value = detail?.report
    notice.value = state.notice
    if (state.notice) {
      title.value = state.notice.title
      description.value = state.notice.description
    } else if (report.value) {
      if (!title.value) title.value = ('寻找' + report.value.publicTags.join('、') + '的' + report.value.category.label).slice(0, 80)
      if (!description.value) description.value = '在' + report.value.area.label + '附近遗失物品，特征为' + report.value.publicTags.join('、') + '。如有线索请站内留言，谢谢！'
    }
    loaded.value = true
  } catch (e) { error.value = errorMessage(e) }
  finally { loading.value = false }
}

async function publish() {
  if (!canPublish.value || saving.value || !loaded.value) return
  error.value = ''
  saving.value = true
  try {
    const response = await auth.withSession(csrf => noticeApi.publish(props.reportId, {
      title: title.value.trim(), description: description.value.trim(),
    }, csrf))
    notice.value = response.notice
    expanded.value = false
    if (notice.value) emit('published', notice.value.id)
  } catch (e) { error.value = errorMessage(e) }
  finally { saving.value = false }
}
async function withdraw() {
  if (saving.value || !notice.value?.active) return
  saving.value = true; error.value = ''
  try {
    notice.value = (await auth.withSession(csrf => noticeApi.withdraw(props.reportId, csrf))).notice
    expanded.value = false
  } catch (e) { error.value = errorMessage(e) }
  finally { saving.value = false }
}
onMounted(load)
</script>

<template>
  <section class="notice-manager">
    <div class="manager-header"><h2><q-icon name="campaign" size="20px" /> 公开寻物启事</h2>
      <span v-if="loaded" class="manager-badge">{{ notice?.visible && canPublish ? '已公开' : notice?.active ? '暂时隐藏' : notice ? '已撤下' : '未公开' }}</span></div>
    <p class="manager-intro">公开启事及物品照片可供其他同学浏览和提供线索，你的登记仍会持续自动匹配。私密特征及联系方式不会公开。</p>
    <p v-if="loading" role="status">正在读取发布状态…</p>
    <p v-if="error" role="alert" class="manager-error">{{ error }}</p>
    <button v-if="!loaded && !loading" class="button secondary" type="button" @click="load">重试</button>
    <template v-if="loaded">
      <div v-if="notice && !expanded" class="manager-preview">
        <strong>{{ notice.title }}</strong><p>{{ notice.description }}</p>
      </div>
      <div v-if="notice?.active && !canPublish" class="manager-preview">登记当前不在寻物状态，启事已隐藏。仍可手动撤下。</div>
      <form v-if="expanded && canPublish" class="manager-form" @submit.prevent="publish">
        <label>公开标题<input v-model="title" minlength="2" maxlength="80" required :disabled="saving" placeholder="例如：寻找一把黑色折叠伞" /></label>
        <label>公开说明<textarea v-model="description" minlength="5" maxlength="500" required rows="4" :disabled="saving" placeholder="描述遗失物品及可能地点，勿填写私人联系方式" /></label>
        <div v-if="report" class="manager-preview"><strong>同时公开以下登记信息</strong>
          <span>{{ report.category.label }} · {{ report.area.label }} · {{ dateLabel }}</span>
          <span>公开特征 {{ report.publicTags.join('、') }}</span>
          <span>物品照片（如已上传）</span>
          <span>站内昵称 {{ auth.profile?.nickname }}</span>
        </div>
        <div class="manager-actions">
          <button class="button primary" type="submit" :disabled="saving">{{ saving ? '正在发布…' : notice?.active ? '确认修改公开启事' : '确认公开发布' }}</button>
          <button class="button secondary" type="button" :disabled="saving" @click="expanded = false">取消</button>
        </div>
      </form>
      <div v-else class="manager-actions">
        <button v-if="canPublish" class="button primary" type="button" :disabled="saving" @click="expanded = true">{{ notice?.active ? '修改启事' : '发布公开启事' }}</button>
        <RouterLink v-if="notice?.visible && canPublish" :to="{ name: 'notice-detail', params: { id: notice.id } }" class="button secondary">查看公开启事</RouterLink>
        <button v-if="notice?.active" type="button" class="button secondary" :disabled="saving" @click="withdraw">{{ saving ? '处理中…' : '撤下启事' }}</button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.notice-manager { display: grid; gap: 12px; min-width: 0; }
.manager-header { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.manager-header h2 { display: flex; align-items: center; gap: 6px; font-size: 16px; margin: 0; }
.manager-badge { padding: 4px 8px; border-radius: 999px; background: var(--accent); color: var(--primary); font-size: 12px; white-space: nowrap; }
.manager-intro { color: var(--muted); font-size: 13px; margin: 0; }
.manager-preview { padding: 12px; background: var(--accent); border-radius: 9px; display: grid; gap: 6px; overflow-wrap: anywhere; }
.manager-preview p { white-space: pre-wrap; margin: 0; }
.manager-preview span { font-size: 13px; }
.manager-form { display: grid; gap: 10px; }
.manager-form label { display: grid; gap: 5px; font-size: 13px; font-weight: 600; }
.manager-form input, .manager-form textarea { box-sizing: border-box; width: 100%; min-width: 0; padding: 10px; border: 1px solid var(--border); border-radius: 9px; color: var(--ink); background: var(--surface); font: inherit; }
.manager-actions { display: flex; gap: 8px; flex-wrap: wrap; }
.manager-error { color: #b3261e; }
</style>
