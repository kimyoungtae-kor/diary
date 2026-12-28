<script setup>
import { nextTick, ref } from 'vue'
import { call, resetCsrf } from './diary.js'

defineProps({
  checking: Boolean,
  connectionError: String,
  message: String,
})
const emit = defineEmits(['signed-in', 'retry'])
const registering = ref(false)
const loginId = ref('')
const password = ref('')
const pending = ref(false)
const errorMessage = ref('')
const note = ref('')
const accountInput = ref(null)

function changeMode(next) {
  if (pending.value) return
  registering.value = next
  password.value = ''
  errorMessage.value = ''
  note.value = ''
  nextTick(() => accountInput.value?.focus())
}

async function submit() {
  if (pending.value) return
  pending.value = true
  errorMessage.value = ''
  note.value = ''
  try {
    if (registering.value) {
      const account = await call('/auth/register', 'POST', { loginId: loginId.value.trim(), password: password.value })
      if (!account?.loginId) throw new Error('가입 결과를 확인할 수 없습니다.')
      loginId.value = account.loginId
      registering.value = false
      note.value = '계정을 만들었습니다. 비밀번호를 입력해 로그인해 주세요.'
      resetCsrf()
    } else {
      const fields = new URLSearchParams({ username: loginId.value.trim(), password: password.value })
      const account = await call('/auth/login', 'POST', fields)
      if (!account?.loginId) throw new Error('로그인 상태를 확인할 수 없습니다.')
      resetCsrf()
      emit('signed-in', account)
    }
  } catch (error) {
    errorMessage.value = error.message
  } finally {
    password.value = ''
    pending.value = false
  }
}
</script>

<template>
  <main class="auth-page" aria-labelledby="auth-title">
    <div class="auth-layout">
      <section class="auth-intro" aria-label="PDS 다이어리 소개">
        <div class="identity auth-identity">
          <span class="notebook-mark" aria-hidden="true"><i></i><i></i><i></i></span>
          <span>PDS 다이어리<small>PLAN · DO · SEE</small></span>
        </div>
        <p class="auth-intro-title">오늘의 기록을<br />다음 계획으로</p>
        <ul class="auth-steps">
          <li><span aria-hidden="true">P</span><strong>계획</strong><span>목표와 할 일 정하기</span></li>
          <li><span aria-hidden="true">D</span><strong>실행</strong><span>쓴 시간과 막힌 이유 기록하기</span></li>
          <li><span aria-hidden="true">S</span><strong>회고</strong><span>다음 계획에 개선점 반영하기</span></li>
        </ul>
        <a class="button auth-example" href="/?demo=1">로그인 없이 예시 보기 <span aria-hidden="true">→</span></a>
      </section>

      <section class="auth-card" aria-labelledby="auth-title">
        <template v-if="checking">
          <h1 id="auth-title">다이어리를 여는 중</h1>
          <p role="status">로그인 상태를 확인하고 있어요.</p>
        </template>
        <template v-else-if="connectionError">
          <h1 id="auth-title">연결을 확인해 주세요</h1>
          <p class="alert" role="alert">{{ connectionError }}</p>
          <button class="button primary" type="button" @click="emit('retry')">다시 연결</button>
        </template>
        <template v-else>
          <h1 id="auth-title">{{ registering ? '회원가입' : '로그인' }}</h1>
          <p class="subtle">{{ registering ? '앞으로 사용할 아이디와 비밀번호를 정해 주세요.' : '계획과 실행 기록을 보려면 로그인해 주세요.' }}</p>
          <p v-if="note || message" class="status-text" role="status">{{ note || message }}</p>

          <form class="form auth-form" :aria-busy="pending" @submit.prevent="submit">
            <label for="auth-login-id">아이디</label>
            <input id="auth-login-id" ref="accountInput" v-model="loginId" name="username" required maxlength="64" :minlength="registering ? 3 : undefined"
              :pattern="registering ? '[A-Za-z0-9][A-Za-z0-9._\\-]{2,63}' : undefined" autocomplete="username" autocapitalize="none" spellcheck="false"
              :aria-describedby="registering ? 'auth-id-hint' : undefined" :disabled="pending" />
            <small v-if="registering" id="auth-id-hint">영문 또는 숫자로 시작하는 3~64자. 점, 밑줄, 하이픈을 쓸 수 있어요.</small>

            <label for="auth-password">비밀번호</label>
            <input id="auth-password" v-model="password" name="password" required maxlength="128" :minlength="registering ? 12 : undefined"
              type="password" :autocomplete="registering ? 'new-password' : 'current-password'"
              :aria-describedby="registering ? 'auth-password-hint' : undefined" :disabled="pending" />
            <small v-if="registering" id="auth-password-hint">12~128자로 입력해 주세요.</small>

            <p v-if="errorMessage" class="alert" role="alert">{{ errorMessage }}</p>
            <button class="button primary" type="submit" :disabled="pending">
              {{ pending ? (registering ? '가입 중…' : '로그인 중…') : (registering ? '가입하기' : '로그인') }}
            </button>
          </form>
          <div class="auth-mode">
            <p>{{ registering ? '이미 계정이 있나요?' : '처음 사용하시나요?' }}</p>
            <button class="button ghost" type="button" :disabled="pending" @click="changeMode(!registering)">
              {{ registering ? '로그인으로 돌아가기' : '회원가입' }}
            </button>
          </div>
        </template>
      </section>
    </div>
  </main>
</template>
