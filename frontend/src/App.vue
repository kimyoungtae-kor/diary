<script setup>
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import AuthGate from './AuthGate.vue'
import { call as request, displayDate, displayTime, dateToUtc, kstDate, localMinute, minuteGap, priorities, query, resetCsrf, shiftDate, tabs, thisWeek } from './diary.js'

const currentUrl = new URL(window.location.href)
const initialTab = currentUrl.searchParams.get('tab')
const defaultFilters = { q: '', status: '', priority: '', tag: '' }
const activeTab = ref(tabs.some(tab => tab.id === initialTab) ? initialTab : 'plan')
const selectedId = ref(currentUrl.searchParams.get('plan') || '')
const plans = ref([])
const plan = ref(null)
const revisions = ref([])
const tasks = ref([])
const filteredTasks = ref([])
const executions = ref([])
const reviews = ref([])
const summary = ref(null)
const today = ref(kstDate())
const selectedDay = ref(today.value)
const loading = ref(true)
const refreshingTasks = ref(false)
const saving = ref(false)
const pageError = ref('')
const status = ref('')
const formError = ref('')
const filters = ref({ ...defaultFilters })
const reviewRange = ref({ from: '', to: '' })
const appliedRange = ref({ from: '', to: '' })
const reviewDraft = ref({ reflection: '', improvement: '' })
const activeMetric = ref('')
const taskFocus = ref('')
const drawer = ref(null)
const form = ref(null)
const modal = ref(null)
const reviewInput = ref(null)
const taskSearch = ref(null)
const metricDetail = ref(null)
const reviewReflection = ref(null)
const account = ref(null)
const checkingSession = ref(true)
const connectionError = ref('')
const accountMessage = ref('')
const signingOut = ref(false)
let accountVersion = 0
let workspaceRequest = 0
let taskRequest = 0
let recapRequest = 0

const week = computed(() => thisWeek(today.value))
const activeSection = computed(() => tabs.find(tab => tab.id === activeTab.value))
const hasTaskFilters = computed(() => Object.values(filters.value).some(Boolean))
const sections = computed(() => {
  const onDay = tasks.value.filter(task => task.dueDate === selectedDay.value)
  return { due: onDay.length, done: onDay.filter(task => task.status === 'COMPLETED').length }
})
const tagOptions = computed(() => [...new Set(tasks.value.flatMap(task => task.tags || []))].sort((a, b) => a.localeCompare(b, 'ko')))
const executionMinuteGap = computed(() => drawer.value?.kind === 'execution' ? minuteGap(form.value.startedAt, form.value.endedAt) : null)
const timeline = computed(() => {
  const groups = new Map()
  for (const entry of executions.value) {
    if (taskFocus.value && String(entry.taskId) !== taskFocus.value) continue
    const day = kstDate(entry.startedAt)
    if (!groups.has(day)) groups.set(day, [])
    groups.get(day).push(entry)
  }
  return [...groups].sort(([first], [second]) => second.localeCompare(first))
})
const metrics = [
  { key: 'planned', label: '계획한 할 일', unit: '개', detail: '선택한 계획의 삭제되지 않은 할 일' },
  { key: 'completed', label: '완료', unit: '개', detail: '현재 완료 상태인 할 일' },
  { key: 'overdue', label: '지연', unit: '개', detail: '서울 기준 오늘보다 마감이 빠른 미완료 할 일' },
  { key: 'blocked', label: '막힘', unit: '개', detail: '막힘 사유가 하나 이상 기록된 할 일' },
  { key: 'estimatedMinutes', label: '예상 시간', unit: '분', detail: '대상 할 일의 예상 시간 합계' },
  { key: 'actualMinutes', label: '실제 시간', unit: '분', detail: '대상 할 일에 연결된 실행 기록 시간 합계' },
  { key: 'differenceMinutes', label: '시간 차이', unit: '분', detail: '실제 시간에서 예상 시간을 뺀 값' },
]
const selectedMetric = computed(() => metrics.find(metric => metric.key === activeMetric.value))
const selectedEvidence = computed(() => {
  if (!activeMetric.value) return { tasks: [], executions: [] }
  const list = summary.value?.evidence?.[activeMetric.value]
  if (activeMetric.value === 'differenceMinutes') return { tasks: list?.tasks || [], executions: list?.executions || [] }
  if (activeMetric.value === 'actualMinutes') return { tasks: [], executions: list || [] }
  return { tasks: list || [], executions: [] }
})
const firstRevision = computed(() => revisions.value.find(revision => revision.version === 1) || revisions.value.at(-1) || plan.value)
const dialogTitle = computed(() => {
  const current = drawer.value
  if (current?.kind === 'plan') return current.sourceReview ? '다음 계획 작성' : current.edit ? '계획 수정' : '새 계획'
  if (current?.kind === 'task') return current.edit ? '할 일 수정' : '할 일 추가'
  if (current?.kind === 'execution') return '실행 기록 추가'
  if (current?.kind === 'delete') return '할 일 삭제'
  if (current?.kind === 'password') return '비밀번호 변경'
  return ''
})

function syncUrl() {
  const url = new URL(window.location.href)
  if (selectedId.value) url.searchParams.set('plan', selectedId.value)
  else url.searchParams.delete('plan')
  if (activeTab.value === 'plan') url.searchParams.delete('tab')
  else url.searchParams.set('tab', activeTab.value)
  window.history.replaceState({}, '', url)
}

function clearAccount(message) {
  ++accountVersion
  ++workspaceRequest
  ++taskRequest
  ++recapRequest
  resetCsrf()
  modal.value?.close()
  account.value = null
  accountMessage.value = message
  plans.value = []
  plan.value = null
  revisions.value = []
  tasks.value = []
  filteredTasks.value = []
  executions.value = []
  reviews.value = []
  summary.value = null
  drawer.value = null
  form.value = null
  pageError.value = ''
  formError.value = ''
  status.value = ''
  loading.value = false
  refreshingTasks.value = false
  saving.value = false
  completionKeys.clear()
  selectedId.value = ''
  activeTab.value = 'plan'
  selectedDay.value = today.value = kstDate()
  resetPlanState()
  syncUrl()
}

async function isSignedOut(error) {
  if (error.status === 401) return true
  if (error.status !== 403) return false
  try { await request('/auth/me') }
  catch (checkError) { return checkError.status === 401 }
  return false
}

async function call(path, method, body) {
  const version = accountVersion
  try {
    const result = await request(path, method, body)
    if (version !== accountVersion) throw new Error('로그인 상태가 바뀌었습니다.')
    return result
  } catch (error) {
    if (version === accountVersion && await isSignedOut(error) && version === accountVersion) {
      clearAccount('다시 로그인해 주세요. 로그인 시간이 지났거나 세션이 끝났습니다.')
    }
    throw error
  }
}

function openAccount(user) {
  if (!user?.loginId) throw new Error('로그인 상태를 확인할 수 없습니다.')
  ++accountVersion
  account.value = user
  accountMessage.value = ''
  loadApp()
}

async function restoreAccount() {
  checkingSession.value = true
  connectionError.value = ''
  try { openAccount(await request('/auth/me')) }
  catch (error) {
    if (error.status !== 401) connectionError.value = '로그인 상태를 확인할 수 없습니다. 서버 연결을 확인해 주세요.'
  } finally { checkingSession.value = false }
}

async function signOut() {
  if (signingOut.value || saving.value) return
  signingOut.value = true
  try {
    await request('/auth/logout', 'POST')
    clearAccount('로그아웃했습니다.')
  } catch (error) {
    if (await isSignedOut(error)) clearAccount('로그인 세션이 끝났습니다.')
    else pageError.value = error.message
  } finally { signingOut.value = false }
}

async function changePassword({ currentPassword, newPassword, confirmPassword }) {
  if (newPassword !== confirmPassword) {
    formError.value = '새 비밀번호와 확인 값이 일치하지 않습니다.'
    return
  }
  const saved = await mutate(() => call('/auth/password', 'POST', { currentPassword, newPassword }), '', true)
  if (saved) clearAccount('비밀번호를 변경했습니다. 새 비밀번호로 다시 로그인해 주세요.')
}

async function refreshWorkspace(id) {
  const version = ++workspaceRequest
  ++taskRequest
  ++recapRequest
  refreshingTasks.value = false
  if (!id) {
    plan.value = null
    revisions.value = []
    tasks.value = []
    filteredTasks.value = []
    executions.value = []
    reviews.value = []
    summary.value = null
    return
  }
  const path = `/plans/${encodeURIComponent(id)}`
  const filterQuery = query(filters.value)
  const values = await Promise.all([
    call(path), call(`${path}/revisions`), call(`${path}/tasks`),
    filterQuery ? call(`${path}/tasks${filterQuery}`) : null,
    call(`${path}/executions`), call(`${path}/reviews`), call(`${path}/summary${query(appliedRange.value)}`),
  ])
  if (version !== workspaceRequest) return
  const [newPlan, newRevisions, newTasks, matches, newExecutions, newReviews, newSummary] = values
  plan.value = newPlan
  revisions.value = newRevisions
  tasks.value = newTasks
  filteredTasks.value = matches ?? newTasks
  executions.value = newExecutions
  reviews.value = newReviews
  summary.value = newSummary
  if (newSummary.today) today.value = newSummary.today
}

function resetPlanState() {
  filters.value = { ...defaultFilters }
  reviewDraft.value = { reflection: '', improvement: '' }
  reviewRange.value = { from: '', to: '' }
  appliedRange.value = { from: '', to: '' }
  activeMetric.value = ''
  taskFocus.value = ''
}

async function loadApp() {
  const version = accountVersion
  loading.value = true
  pageError.value = ''
  try {
    plans.value = await call('/plans')
    if (!plans.value.some(item => String(item.id) === selectedId.value)) selectedId.value = String(plans.value[0]?.id ?? '')
    await refreshWorkspace(selectedId.value)
    syncUrl()
  } catch (error) { if (version === accountVersion) pageError.value = error.message }
  finally { if (version === accountVersion) loading.value = false }
}

async function choosePlan(id) {
  const next = String(id)
  if (next === selectedId.value) return
  resetPlanState()
  selectedId.value = next
  plan.value = null
  await loadApp()
}

function chooseTab(id) {
  activeTab.value = id
  if (id !== 'do') taskFocus.value = ''
  syncUrl()
}

async function loadTasks() {
  const id = selectedId.value
  if (!account.value || !id || loading.value) return
  const version = ++taskRequest
  const workspace = workspaceRequest
  refreshingTasks.value = true
  try {
    const data = await call(`/plans/${encodeURIComponent(id)}/tasks${query(filters.value)}`)
    if (version === taskRequest && workspace === workspaceRequest) filteredTasks.value = data
  } catch (error) {
    if (version === taskRequest && workspace === workspaceRequest) pageError.value = error.message
  } finally {
    if (version === taskRequest) refreshingTasks.value = false
  }
}

watch(filters, (_, __, onCleanup) => {
  const timer = setTimeout(loadTasks, 180)
  onCleanup(() => clearTimeout(timer))
}, { deep: true })

function clearTaskFilters() {
  filters.value = { ...defaultFilters }
  taskSearch.value?.focus()
}

async function applyRange() {
  if (reviewRange.value.from && reviewRange.value.to && reviewRange.value.from > reviewRange.value.to) {
    pageError.value = '회고 종료일은 시작일과 같거나 이후여야 합니다.'
    return false
  }
  const version = ++recapRequest
  const workspace = workspaceRequest
  const range = { ...reviewRange.value }
  pageError.value = ''
  try {
    const data = await call(`/plans/${selectedId.value}/summary${query(range)}`)
    if (version === recapRequest && workspace === workspaceRequest) {
      summary.value = data
      appliedRange.value = range
      return true
    }
  } catch (error) {
    if (version === recapRequest && workspace === workspaceRequest) pageError.value = error.message
  }
  return false
}

async function openTodayObservation() {
  const day = kstDate()
  reviewRange.value = { from: day, to: day }
  if (await applyRange()) reviewReflection.value?.focus()
}

function showDialog(settings, data) {
  if (saving.value || signingOut.value || drawer.value) return
  formError.value = ''
  form.value = data
  drawer.value = settings
  nextTick(() => modal.value?.showModal())
}

function closeDialog() {
  if (saving.value) return
  modal.value?.close()
}

function openPlan(existing = null, sourceReview = null) {
  const nextDay = sourceReview && plan.value ? shiftDate(plan.value.endDate, 1) : today.value
  showDialog({ kind: 'plan', edit: Boolean(existing), id: existing?.id, sourceReview }, {
    title: existing?.title || '', startDate: existing?.startDate || nextDay,
    endDate: existing?.endDate || shiftDate(nextDay, 6), priority: existing?.priority || 'MEDIUM',
    successCriteria: existing?.successCriteria || '', estimatedMinutes: existing?.estimatedMinutes ?? 60,
  })
}

function openTask(existing = null) {
  showDialog({ kind: 'task', edit: Boolean(existing), id: existing?.id }, {
    title: existing?.title || '', notes: existing?.notes || '', priority: existing?.priority || 'MEDIUM',
    dueDate: existing?.dueDate || selectedDay.value || today.value, estimatedMinutes: existing?.estimatedMinutes ?? 30,
    tags: (existing?.tags || []).join(', '),
  })
}

function openExecution(task = null) {
  const now = new Date()
  showDialog({ kind: 'execution' }, {
    taskId: String(task?.id ?? taskFocus.value ?? ''), startedAt: localMinute(new Date(now.getTime() - 30 * 60000)),
    endedAt: localMinute(now), actualMinutes: 30, blocker: '',
  })
}

function setElapsed() {
  if (executionMinuteGap.value !== null) form.value.actualMinutes = executionMinuteGap.value
}

async function mutate(action, message, insideDialog = false) {
  if (saving.value || signingOut.value) return false
  const version = accountVersion
  saving.value = true
  if (insideDialog) formError.value = ''
  pageError.value = ''
  status.value = '저장 중…'
  try {
    await action()
    if (insideDialog) modal.value?.close()
    status.value = message
    return true
  } catch (error) {
    if (version === accountVersion) {
      status.value = '저장 실패'
      if (insideDialog) formError.value = error.message
      else pageError.value = error.message
    }
    return false
  } finally { if (version === accountVersion) saving.value = false }
}

async function refreshAfterSave() {
  const version = accountVersion
  try { await refreshWorkspace(selectedId.value) }
  catch (error) { if (version === accountVersion) pageError.value = `저장은 완료됐지만 목록을 읽지 못했습니다. ${error.message}` }
}

async function submitDialog() {
  const { kind, edit, id, sourceReview } = drawer.value
  const values = { ...form.value }
  if (kind === 'password') {
    await changePassword(values)
    return
  }
  if (kind === 'plan') {
    if (sourceReview) values.sourceReviewId = sourceReview.id
    const message = sourceReview ? '개선점을 반영한 다음 계획을 저장했습니다.' : '계획을 저장했습니다.'
    const saved = await mutate(async () => {
      const created = await call(edit ? `/plans/${id}` : '/plans', edit ? 'PUT' : 'POST', values)
      plans.value = edit ? plans.value.map(item => String(item.id) === String(created.id) ? created : item) : [created, ...plans.value]
      if (!edit) {
        resetPlanState()
        selectedId.value = String(created.id)
        chooseTab('plan')
      }
    }, message, true)
    if (saved) await refreshAfterSave()
  } else if (kind === 'task') {
    values.tags = [...new Set(values.tags.split(',').map(item => item.trim()).filter(Boolean))]
    const saved = await mutate(() => call(edit ? `/tasks/${id}` : `/plans/${selectedId.value}/tasks`, edit ? 'PUT' : 'POST', values), '할 일을 저장했습니다.', true)
    if (saved) await refreshAfterSave()
  } else if (kind === 'execution') {
    if (!values.taskId || executionMinuteGap.value === null || values.actualMinutes > executionMinuteGap.value) {
      formError.value = '할 일을 선택하고, 종료 시각과 실제 소요 시간을 확인해 주세요.'
      return
    }
    const payload = { startedAt: dateToUtc(values.startedAt), endedAt: dateToUtc(values.endedAt), actualMinutes: values.actualMinutes, blocker: values.blocker }
    const saved = await mutate(() => call(`/tasks/${values.taskId}/executions`, 'POST', payload), '실행 기록을 저장했습니다.', true)
    if (saved) await refreshAfterSave()
  } else if (kind === 'delete') {
    const saved = await mutate(() => call(`/tasks/${id}`, 'DELETE'), '할 일을 삭제했습니다.', true)
    if (saved) await refreshAfterSave()
  }
}

const completionKeys = new Map()
async function markTask(task) {
  const complete = task.status !== 'COMPLETED'
  const key = `${task.id}:${task.completionCycle}`
  const payload = { completionCycle: task.completionCycle }
  if (complete) {
    if (!completionKeys.has(key)) completionKeys.set(key, crypto.randomUUID())
    payload.requestKey = completionKeys.get(key)
  }
  const saved = await mutate(() => call(`/tasks/${task.id}/${complete ? 'complete' : 'reopen'}`, 'POST', payload),
    complete ? '완료로 기록했습니다.' : '진행 중으로 되돌렸습니다.')
  if (saved) {
    completionKeys.delete(key)
    await refreshAfterSave()
  }
}

async function saveReview() {
  const payload = {
    ...reviewDraft.value,
    fromDate: appliedRange.value.from || null,
    toDate: appliedRange.value.to || null,
  }
  const saved = await mutate(() => call(`/plans/${selectedId.value}/reviews`, 'POST', payload), '회고를 저장했습니다.')
  if (saved) {
    reviewDraft.value = { reflection: '', improvement: '' }
    await refreshAfterSave()
  }
}

function useSuggestion(suggestion) {
  reviewDraft.value.improvement = suggestion
  nextTick(() => reviewInput.value?.focus())
}

function showMetric(key) {
  if (!metrics.some(metric => metric.key === key)) return
  activeMetric.value = activeMetric.value === key ? '' : key
  if (activeMetric.value) nextTick(() => metricDetail.value?.focus())
}

function showTask(taskId) {
  chooseTab('do')
  taskFocus.value = String(taskId)
  nextTick(() => document.getElementById('execution-list')?.focus())
}

function metricValue(metric) {
  const number = summary.value?.[metric.key] ?? 0
  return metric.key === 'differenceMinutes' && number > 0 ? `+${number}` : number
}

onMounted(restoreAccount)
</script>

<template>
  <AuthGate v-if="!account" :checking="checkingSession" :connection-error="connectionError" :message="accountMessage"
    @signed-in="openAccount" @retry="restoreAccount" />
  <template v-else>
  <a class="skip" href="#main">본문으로 이동</a>
  <div class="shell">
    <aside class="sidebar" aria-label="다이어리 메뉴">
      <a class="identity" href="#main" @click="chooseTab('plan')">
        <span class="notebook-mark" aria-hidden="true"><i></i><i></i><i></i></span>
        <span>PDS 다이어리<small>PLAN · DO · SEE</small></span>
      </a>
      <nav class="primary-nav" aria-label="다이어리 섹션">
        <button v-for="tab in tabs" :key="tab.id" :class="{ current: activeTab === tab.id }"
            :aria-current="activeTab === tab.id ? 'page' : undefined" type="button" @click="chooseTab(tab.id)">
          <span class="nav-letter" aria-hidden="true">{{ tab.letter }}</span><span>{{ tab.label }}</span><small>{{ tab.english }}</small>
        </button>
      </nav>
      <div class="sidebar-foot">
        <a class="export" href="/api/export" download="pds-diary.json"><span class="download-mark" aria-hidden="true"></span>전체 기록 내보내기</a>
        <p>모든 날짜와 시각은 서울 기준</p>
      </div>
    </aside>

    <div class="workspace">
      <header class="workspace-head">
        <div class="mobile-brand"><span class="notebook-mark" aria-hidden="true"><i></i><i></i><i></i></span>PDS 다이어리</div>
        <div class="header-date"><time :datetime="today">{{ displayDate(today) }}</time><small>서울 기준</small></div>
        <a href="/api/export" class="mobile-export" download="pds-diary.json" aria-label="전체 기록 내보내기"><span class="download-mark" aria-hidden="true"></span>내보내기</a>
        <div class="workspace-account">
          <span :title="account.loginId">{{ account.loginId }}</span>
          <button class="button outline compact" type="button" :disabled="signingOut || saving"
            @click="showDialog({ kind: 'password' }, { currentPassword: '', newPassword: '', confirmPassword: '' })">비밀번호 변경</button>
          <button class="button outline compact" type="button" :disabled="signingOut || saving" @click="signOut">
            {{ signingOut ? '로그아웃 중…' : '로그아웃' }}
          </button>
        </div>
      </header>

      <main id="main" tabindex="-1" class="content" :aria-busy="loading">
        <section class="section-heading" aria-labelledby="view-title">
          <h1 id="view-title">{{ activeSection.label }}</h1>
          <button v-if="plans.length" class="button primary" type="button" :disabled="loading || saving" @click="openPlan()">새 계획</button>
        </section>

        <div v-if="plans.length" class="context-strip" :class="{ 'with-week': activeTab === 'plan' && plan }">
          <label class="context-field">보고 있는 계획
            <select :value="selectedId" :disabled="loading || saving" @change="choosePlan($event.target.value)">
              <option v-for="entry in plans" :key="entry.id" :value="String(entry.id)">{{ entry.title }}</option>
            </select>
          </label>
          <div v-if="activeTab === 'plan' && plan" class="week-context">
            <div class="week" role="group" aria-label="마감 진행률을 확인할 날짜">
              <button v-for="day in week" :key="day.day" type="button" :class="{ today: day.day === today }"
                  :aria-current="day.day === today ? 'date' : undefined" :aria-pressed="day.day === selectedDay"
                  :aria-label="`${displayDate(day.day)} ${day.label}요일`"
                  @click="selectedDay = day.day"><span>{{ day.label }}</span><strong>{{ Number(day.day.slice(-2)) }}</strong></button>
            </div>
            <div class="dated-overview">
              <div class="dated-caption" role="status">
                <span><time :datetime="selectedDay">{{ displayDate(selectedDay).slice(5) }}</time> 마감</span>
                <strong>{{ sections.due ? `${sections.done} / ${sections.due} 완료` : '할 일 없음' }}</strong>
              </div>
              <meter v-if="sections.due" :value="sections.done" :max="sections.due" aria-label="선택한 날짜에 마감하는 할 일의 완료 수"></meter>
            </div>
          </div>
        </div>

        <div v-if="pageError" class="alert" role="alert"><span>{{ pageError }}</span><button class="button ghost compact" type="button" @click="loadApp">다시 불러오기</button></div>
        <p v-if="status" class="status-text" role="status">{{ status }}</p>
        <section v-if="loading" class="paper state" role="status"><h2>기록을 불러오는 중</h2></section>
        <section v-else-if="!plan" class="empty-spread paper">
          <div class="empty-copy">
            <h2 v-if="!pageError">이번 주에 무엇을 해 볼까요?</h2>
            <h2 v-else>다이어리를 열 수 없어요</h2>
            <p v-if="!pageError">목표 하나와 예상 시간을 적어 보세요. 실행을 기록하면 회고에서 다음 계획의 힌트를 찾을 수 있어요.</p>
            <button v-if="!pageError" class="button primary" type="button" @click="openPlan()">첫 계획 작성</button>
          </div>
          <div class="empty-illustration" aria-hidden="true">
            <div class="paper-mini"><div class="mini-heading">나의 한 주</div><div class="mini-line"><i></i><b></b></div><div class="mini-line"><i></i><b></b></div><div class="mini-line"><i></i><b></b></div><div class="paper-bookmark"></div></div>
          </div>
        </section>

        <template v-else-if="activeTab === 'plan'">
          <section class="paper plan-card">
            <div class="plan-top">
              <div><h2>{{ plan.title }}</h2><p class="plan-period">{{ displayDate(plan.startDate) }} – {{ displayDate(plan.endDate) }}</p></div>
              <button class="button outline compact" type="button" @click="openPlan(plan)">계획 수정</button>
            </div>
            <dl class="plan-details">
              <div><dt>성공 기준</dt><dd class="plan-criteria">{{ plan.successCriteria }}</dd></div>
              <div><dt>우선순위</dt><dd>{{ priorities[plan.priority] }}</dd></div>
              <div><dt>총 예상 시간</dt><dd>{{ plan.estimatedMinutes }}분</dd></div>
            </dl>
            <p v-if="plan.carriedImprovement" class="carried"><strong>이전 회고에서 가져온 개선점</strong><span>{{ plan.carriedImprovement }}</span></p>
            <details class="revisions">
              <summary>최초 계획과 수정 이력<small v-if="revisions.length">{{ revisions.length }}개 버전</small></summary>
              <div class="revision-grid">
                <article v-for="item in [{ label: '최초 계획', value: firstRevision }, { label: '현재 계획', value: plan }]" :key="item.label" class="revision">
                  <h3>{{ item.label }}<span>버전 {{ item.value.version ?? 1 }}</span></h3>
                  <p class="revision-title">{{ item.value.title }}</p>
                  <p>{{ item.value.successCriteria }}</p>
                  <small>{{ displayDate(item.value.startDate) }} – {{ displayDate(item.value.endDate) }} · {{ priorities[item.value.priority] }} · {{ item.value.estimatedMinutes }}분</small>
                </article>
              </div>
              <ol v-if="revisions.length > 1"><li v-for="revision in revisions" :key="revision.version">
                <strong>버전 {{ revision.version }} · {{ revision.title }}</strong>
                <small>{{ displayTime(revision.createdAt) }} · {{ displayDate(revision.startDate) }} – {{ displayDate(revision.endDate) }} · {{ priorities[revision.priority] }} · {{ revision.estimatedMinutes }}분</small>
                <p>{{ revision.successCriteria }}</p>
              </li></ol>
            </details>
          </section>

          <section class="paper panel">
            <div class="panel-heading"><div><h2>할 일</h2><p>정렬 · 마감일 빠른 순, 우선순위 높은 순, ID 오름차순</p></div>
              <button type="button" class="button primary compact" @click="openTask()">할 일 추가</button></div>
            <div class="task-filters" :aria-busy="refreshingTasks">
              <label>할 일 검색<input ref="taskSearch" v-model="filters.q" type="search" maxlength="100" placeholder="제목, 내용, 태그" /></label>
              <label>상태<select v-model="filters.status"><option value="">전체</option><option value="IN_PROGRESS">진행 중</option><option value="COMPLETED">완료</option></select></label>
              <label>우선순위<select v-model="filters.priority"><option value="">전체</option><option v-for="(title, key) in priorities" :key="key" :value="key">{{ title }}</option></select></label>
              <label>태그<select v-model="filters.tag"><option value="">전체</option><option v-for="tag in tagOptions" :key="tag" :value="tag">{{ tag }}</option></select></label>
            </div>
            <div v-if="hasTaskFilters" class="filter-summary">
              <p role="status">{{ refreshingTasks ? '할 일을 찾는 중…' : `검색 결과 ${filteredTasks.length}개` }}</p>
              <button class="button ghost compact" type="button" @click="clearTaskFilters">검색 조건 초기화</button>
            </div>
            <p v-if="!filteredTasks.length && !refreshingTasks" class="no-results">{{ tasks.length ? '조건에 맞는 할 일이 없어요.' : '아직 할 일이 없어요. 이 계획에서 실제로 할 일을 적어 보세요.' }}</p>
            <ul v-else class="task-list">
              <li v-for="task in filteredTasks" :key="task.id" class="task-row">
                <div><h3>{{ task.title }}</h3><p v-if="task.notes" class="task-notes">{{ task.notes }}</p>
                  <div class="metadata"><span :class="['badge', task.status === 'COMPLETED' && 'done']">{{ task.status === 'COMPLETED' ? '완료' : '진행 중' }}</span><span>{{ displayDate(task.dueDate) }} 마감</span><span>{{ task.estimatedMinutes }}분</span><span class="priority">{{ priorities[task.priority] }}</span><span v-for="tag in task.tags" :key="tag" class="tag">{{ tag }}</span></div>
                </div>
                <div class="row-actions"><button type="button" class="button outline compact" :disabled="saving" @click="markTask(task)">{{ task.status === 'COMPLETED' ? '완료 취소' : '할 일 완료' }}</button>
                  <button type="button" class="button ghost compact" @click="openTask(task)">수정</button>
                  <button type="button" class="button ghost compact danger" @click="showDialog({ kind: 'delete', id: task.id }, { title: task.title })">삭제</button></div>
              </li>
            </ul>
          </section>
        </template>

        <template v-else-if="activeTab === 'do'">
          <section class="paper panel" id="execution-list" tabindex="-1">
            <div class="panel-heading"><div><h2>실행 타임라인</h2><p>{{ plan.title }} · 서울 기준</p></div>
              <button type="button" class="button primary compact" :disabled="!tasks.length" @click="openExecution()">실행 기록 추가</button></div>
            <label class="narrow-field">연결된 할 일
              <select v-model="taskFocus"><option value="">전체 할 일</option><option v-for="task in tasks" :key="task.id" :value="String(task.id)">{{ task.title }}</option></select>
            </label>
            <p v-if="!timeline.length" class="no-results">{{ tasks.length ? '아직 실행 기록이 없어요.' : '계획에서 할 일을 추가한 뒤 실행을 기록할 수 있어요.' }}</p>
            <div v-for="[day, entries] in timeline" :key="day" class="timeline-day">
              <h3>{{ displayDate(day) }}</h3>
              <ul class="timeline">
                <li v-for="entry in entries" :key="entry.id">
                  <div class="timeline-title"><strong>{{ entry.taskTitle }}</strong><span>{{ entry.actualMinutes }}분</span></div>
                  <time>{{ displayTime(entry.startedAt) }} – {{ displayTime(entry.endedAt) }}</time>
                  <p v-if="entry.blocker"><strong>막힌 이유</strong> {{ entry.blocker }}</p>
                </li>
              </ul>
            </div>
          </section>
          <section v-if="tasks.length" class="paper panel">
            <div class="panel-heading"><div><h2>이 계획의 할 일</h2><p>기록 작성과 완료 상태를 따로 관리해요.</p></div></div>
            <ul class="task-list"><li v-for="task in tasks" :key="task.id" class="task-row">
              <div><h3>{{ task.title }}</h3><div class="metadata"><span :class="['badge', task.status === 'COMPLETED' && 'done']">{{ task.status === 'COMPLETED' ? '완료' : '진행 중' }}</span><span>{{ displayDate(task.dueDate) }} 마감</span></div></div>
              <div class="row-actions"><button class="button outline compact" type="button" @click="openExecution(task)">기록 추가</button><button class="button ghost compact" type="button" :disabled="saving" @click="markTask(task)">{{ task.status === 'COMPLETED' ? '완료 취소' : '할 일 완료' }}</button></div>
            </li></ul>
          </section>
        </template>

        <template v-else>
          <section class="paper panel">
            <div class="panel-heading"><div><h2>회고 집계</h2><p>숫자를 눌러 어떤 기록에서 계산됐는지 확인해요.</p></div></div>
            <form class="range-form" @submit.prevent="applyRange">
              <label>마감일 시작<input v-model="reviewRange.from" type="date" /></label>
              <label>마감일 종료<input v-model="reviewRange.to" type="date" :min="reviewRange.from || undefined" /></label>
              <button type="submit" class="button outline compact">기간 적용</button>
              <button v-if="appliedRange.from || appliedRange.to" type="button" class="button ghost compact" @click="reviewRange = { from: '', to: '' }; applyRange()">전체 기간</button>
            </form>
            <p class="range-hint">{{ appliedRange.from || appliedRange.to ? `${displayDate(appliedRange.from)} – ${displayDate(appliedRange.to)}` : '계획 전체' }} · 해당 할 일에 연결된 모든 실행 기록을 합산</p>
            <div class="metric-grid"><button v-for="metric in metrics" :key="metric.key" class="metric" type="button" :aria-expanded="activeMetric === metric.key" @click="showMetric(metric.key)">
              <span>{{ metric.label }}</span><strong>{{ metricValue(metric) }}<small> {{ metric.unit }}</small></strong>
            </button></div>
            <section v-if="selectedMetric" ref="metricDetail" tabindex="-1" class="evidence" aria-label="집계 근거">
              <h3>{{ selectedMetric.label }}의 근거</h3><p>{{ selectedMetric.detail }}</p>
              <p v-if="!selectedEvidence.tasks.length && !selectedEvidence.executions.length">해당하는 기록이 없어요.</p>
              <ul v-if="selectedEvidence.tasks.length"><li v-for="task in selectedEvidence.tasks" :key="task.id">
                <button class="text-button" type="button" @click="showTask(task.id)">{{ task.title }}</button><span>{{ displayDate(task.dueDate) }} · 예상 {{ task.estimatedMinutes }}분</span>
              </li></ul>
              <ul v-if="selectedEvidence.executions.length"><li v-for="entry in selectedEvidence.executions" :key="entry.id">
                <button class="text-button" type="button" @click="showTask(entry.taskId)">{{ entry.taskTitle }}</button><span>{{ displayTime(entry.startedAt) }} · 실제 {{ entry.actualMinutes }}분</span><span v-if="entry.blocker" class="evidence-blocker">{{ entry.blocker }}</span>
              </li></ul>
            </section>
          </section>

          <div class="recap-grid">
            <section class="paper panel recommendations">
              <div class="panel-heading"><div><h2>기록 기반 추천</h2><p>할 일과 실행 기록으로 다음 행동을 제안해요.</p></div></div>
              <div v-if="!summary?.recommendations?.length" class="no-results">이번에 계획과 달라진 점이 있었나요? 회고에 한 줄 남겨 보세요.</div>
              <article v-for="recommendation in summary?.recommendations || []" :key="recommendation.title" class="recommendation">
                <h3>{{ recommendation.title }}</h3><p>{{ recommendation.reason }}</p><strong>{{ recommendation.suggestion }}</strong>
                <div class="row-actions"><button type="button" class="button outline compact" @click="useSuggestion(recommendation.suggestion)">개선점에 넣기</button><button v-if="metrics.some(metric => metric.key === recommendation.metric)" type="button" class="button ghost compact" @click="showMetric(recommendation.metric)">근거 보기</button></div>
              </article>
            </section>
            <section class="paper panel review-sheet">
              <div class="panel-heading"><div><h2>회고 작성</h2><p>다음 계획에서 바꿀 점을 한 줄로 적어 보세요.</p></div>
                <button class="button outline compact" type="button" :disabled="saving" @click="openTodayObservation">오늘 관찰 기록</button></div>
              <p v-if="appliedRange.from === today && appliedRange.to === today" class="range-hint">오늘 완료한 할 일 수와 근거를 적고 회고를 저장해 주세요.</p>
              <form class="form" @submit.prevent="saveReview">
                <label>이번에 돌아볼 점<textarea ref="reviewReflection" v-model="reviewDraft.reflection" rows="4" maxlength="3000" placeholder="계획과 달랐던 이유는 무엇인가요?" /></label>
                <label>다음 계획의 개선점<input ref="reviewInput" v-model="reviewDraft.improvement" required maxlength="500" placeholder="다음에 바꿔 볼 한 가지" /></label>
                <button class="button primary" type="submit" :disabled="saving">회고 저장</button>
              </form>
            </section>
          </div>

          <section v-if="reviews.length" class="paper panel">
            <div class="panel-heading"><div><h2>저장한 회고</h2></div></div>
            <ul class="task-list"><li v-for="review in reviews" :key="review.id" class="task-row">
              <div><h3>{{ review.improvement }}</h3><p v-if="review.reflection" class="task-notes">{{ review.reflection }}</p><small>{{ displayTime(review.createdAt) }} · {{ review.fromDate || review.toDate ? `${displayDate(review.fromDate)} – ${displayDate(review.toDate)}` : '계획 전체' }}</small></div>
              <div class="row-actions"><button v-if="review.followupPlanId" class="button outline compact" type="button" @click="choosePlan(review.followupPlanId); chooseTab('plan')">연결된 계획 열기</button>
                <button v-else class="button outline compact" type="button" @click="openPlan(null, review)">다음 계획에 반영</button></div>
            </li></ul>
          </section>
        </template>
      </main>
    </div>

    <dialog ref="modal" class="entry-dialog" aria-labelledby="dialog-title" @cancel="saving && $event.preventDefault()" @close="drawer = null; form = null; formError = ''">
      <form v-if="drawer && form" class="form" @submit.prevent="submitDialog">
        <div class="dialog-head"><h2 id="dialog-title">{{ dialogTitle }}</h2><button class="button ghost compact" :disabled="saving" type="button" @click="closeDialog">닫기</button></div>
        <template v-if="drawer.kind === 'plan'">
          <p v-if="drawer.sourceReview" class="carried"><strong>반영하는 개선점</strong><span>{{ drawer.sourceReview.improvement }}</span></p>
          <label>계획 제목<input v-model="form.title" required maxlength="120" autofocus placeholder="예: 이번 주 복습 계획" /></label>
          <div class="form-pair"><label>시작일<input v-model="form.startDate" type="date" required /></label><label>종료일<input v-model="form.endDate" type="date" :min="form.startDate" required /></label></div>
          <div class="form-pair"><label>우선순위<select v-model="form.priority"><option v-for="(label, key) in priorities" :key="key" :value="key">{{ label }}</option></select></label>
            <label>총 예상 시간(분)<input v-model.number="form.estimatedMinutes" type="number" min="0" max="525600" required /></label></div>
          <label>성공 기준<textarea v-model="form.successCriteria" required maxlength="1000" rows="3" placeholder="무엇이 되면 이 계획을 끝냈다고 볼 수 있나요?" /></label>
        </template>
        <template v-else-if="drawer.kind === 'task'">
          <label>할 일 제목<input v-model="form.title" required maxlength="120" autofocus /></label>
          <div class="form-pair"><label>마감일<input v-model="form.dueDate" type="date" required /></label>
            <label>우선순위<select v-model="form.priority"><option v-for="(label, key) in priorities" :key="key" :value="key">{{ label }}</option></select></label></div>
          <div class="form-pair"><label>예상 시간(분)<input v-model.number="form.estimatedMinutes" type="number" min="0" max="525600" required /></label><label>태그<input v-model="form.tags" maxlength="430" placeholder="쉼표로 구분" /></label></div>
          <label>내용<textarea v-model="form.notes" maxlength="3000" rows="3" /></label>
        </template>
        <template v-else-if="drawer.kind === 'execution'">
          <label>연결할 할 일<select v-model="form.taskId" required autofocus><option disabled value="">할 일을 선택해 주세요</option><option v-for="task in tasks" :key="task.id" :value="String(task.id)">{{ task.title }}</option></select></label>
          <div class="form-pair"><label>시작 시각 (서울)<input v-model="form.startedAt" required type="datetime-local" @change="setElapsed" /></label><label>종료 시각 (서울)<input v-model="form.endedAt" required type="datetime-local" :min="form.startedAt" @change="setElapsed" /></label></div>
          <label>실제 소요 시간(분)<input v-model.number="form.actualMinutes" required type="number" min="0" :max="Math.min(executionMinuteGap ?? 525600, 525600)" /></label>
          <label>막힌 이유<textarea v-model="form.blocker" maxlength="1500" rows="3" placeholder="막힌 이유가 없다면 비워 두세요." /></label>
        </template>
        <template v-else-if="drawer.kind === 'password'">
          <label>현재 비밀번호<input v-model="form.currentPassword" type="password" autocomplete="current-password" required maxlength="128" autofocus /></label>
          <label>새 비밀번호<input v-model="form.newPassword" type="password" autocomplete="new-password" required minlength="12" maxlength="128" /></label>
          <label>새 비밀번호 확인<input v-model="form.confirmPassword" type="password" autocomplete="new-password" required minlength="12" maxlength="128" /></label>
          <small>변경하면 이 계정의 모든 세션이 종료됩니다.</small>
        </template>
        <p v-else>‘{{ form.title }}’을 기본 목록과 회고 집계에서 지울까요?</p>
        <p v-if="formError" class="alert" role="alert">{{ formError }}</p>
        <div class="dialog-actions"><button type="button" class="button outline" :disabled="saving" @click="closeDialog">취소</button>
          <button type="submit" class="button primary" :class="{ 'danger-fill': drawer.kind === 'delete' }" :disabled="saving">{{ saving ? '저장 중…' : drawer.kind === 'delete' ? '삭제' : '저장' }}</button></div>
      </form>
    </dialog>
  </div>
  </template>
</template>
