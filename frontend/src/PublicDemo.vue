<script setup>
const tasks = [
  { id: 'logs', title: '운영 로그 읽기', estimate: 20, run: { day: '월요일', minutes: 20, note: '오류 유형과 로그 시각을 정리했어요.' } },
  { id: 'compose', title: 'Compose 서비스 상태 확인', estimate: 45, run: { day: '화요일', minutes: 60, note: '실습 환경을 준비하는 데 예상보다 15분이 더 들었어요.' } },
  { id: 'alerts', title: '알림 점검 기준 정리', estimate: 25, run: null },
]
const completed = tasks.filter(task => task.run)
const plannedMinutes = completed.reduce((total, task) => total + task.estimate, 0)
const actualMinutes = completed.reduce((total, task) => total + task.run.minutes, 0)
const extraMinutes = actualMinutes - plannedMinutes

const repository = 'https://github.com/kimyoungtae-kor/diary'
const revision = '0025cfcbfb175bb961eb7afbf37c4617c8ff447e'
const ownerQueries = `${repository}/blob/${revision}/backend/src/main/java/com/pdsdiary/DiaryStore.java`
const authorizationChecks = `${repository}/blob/${revision}/qa/verify-auth.py#L168-L178`
const verification = [
  { action: '계획 조회', owned: 200, other: 404 },
  { action: '할 일 수정', owned: 200, other: 404 },
  { action: '할 일 삭제', owned: 204, other: 404 },
]
</script>

<template>
  <a href="#demo-main" class="skip">예시 본문으로 건너뛰기</a>
  <header class="demo-header">
    <div class="demo-width demo-header-content">
      <a class="identity demo-identity" href="/" aria-label="PDS 다이어리 처음으로">
        <span class="notebook-mark" aria-hidden="true"><i></i><i></i><i></i></span>
        <span>PDS 다이어리<small>PLAN · DO · SEE</small></span>
      </a>
      <a class="button outline demo-login" href="/">로그인으로 돌아가기</a>
    </div>
  </header>

  <main id="demo-main" class="demo-width demo-body" tabindex="-1">
    <section class="demo-hero" aria-labelledby="demo-title">
      <p class="demo-label">가상 데이터 · 읽기 전용</p>
      <h1 id="demo-title">계획부터 다음 계획까지</h1>
      <p class="demo-intro">클라우드 복습 기록을 따라가며, 실행 중에 발견한 문제를 다음 계획에 어떻게 반영하는지 살펴보세요.</p>
      <nav class="demo-nav" aria-label="예시 단계">
        <a href="#sample-plan">계획</a>
        <a href="#sample-execution">실행</a>
        <a href="#sample-review">회고</a>
        <a href="#sample-next">다음 계획</a>
      </nav>
    </section>

    <div class="demo-grid">
      <section id="sample-plan" class="demo-panel" aria-labelledby="sample-plan-title" tabindex="-1">
        <p class="demo-stage">계획</p>
        <h2 id="sample-plan-title">이번 주 클라우드 복습</h2>
        <p class="demo-subtle">서비스가 멈췄을 때 어디부터 확인할지 설명할 수 있어야 해요.</p>
        <ul class="demo-list">
          <li v-for="task in tasks" :key="task.id">
            <strong>{{ task.title }}</strong>
            <span>{{ task.estimate }}분 예정</span>
          </li>
        </ul>
      </section>

      <section id="sample-execution" class="demo-panel" aria-labelledby="sample-execution-title" tabindex="-1">
        <p class="demo-stage">실행</p>
        <h2 id="sample-execution-title">실제로 한 일과 걸린 시간</h2>
        <ol class="demo-timeline">
          <li v-for="task in completed" :id="`run-${task.id}`" :key="task.id" tabindex="-1">
            <p class="demo-meta">{{ task.run.day }} · {{ task.run.minutes }}분</p>
            <strong>{{ task.title }}</strong>
            <p class="demo-subtle">{{ task.run.note }}</p>
          </li>
        </ol>
      </section>

      <section id="sample-review" class="demo-panel" aria-labelledby="sample-review-title" tabindex="-1">
        <p class="demo-stage">회고</p>
        <h2 id="sample-review-title">시간이 더 걸린 이유</h2>
        <dl class="demo-metrics">
          <div><dt>완료</dt><dd>{{ completed.length }}/{{ tasks.length }}개</dd></div>
          <div><dt>완료한 일의 예상</dt><dd>{{ plannedMinutes }}분</dd></div>
          <div><dt>실제 실행</dt><dd>{{ actualMinutes }}분</dd></div>
        </dl>
        <p>실행에 총 {{ extraMinutes }}분이 더 들었어요. 다음 복습에서는 환경 준비와 실습 시간을 따로 잡기로 했어요.</p>
        <a class="demo-link" href="#run-compose">15분이 더 든 실행 기록 보기 <span aria-hidden="true">↑</span></a>
      </section>

      <section id="sample-next" class="demo-panel demo-next" aria-labelledby="sample-next-title" tabindex="-1">
        <p class="demo-stage">다음 계획</p>
        <h2 id="sample-next-title">준비와 실습을 나눠서 계획하기</h2>
        <p class="demo-subtle">지난 회고의 개선점을 다음 할 일에 반영했어요.</p>
        <ul class="demo-list">
          <li><strong>실습 환경과 실행 명령 확인</strong><span>15분 예정</span></li>
          <li><strong>Compose 서비스 상태 점검 실습</strong><span>45분 예정</span></li>
        </ul>
        <a class="demo-link" href="#sample-review">이 계획에 반영한 회고 보기 <span aria-hidden="true">↑</span></a>
      </section>
    </div>

    <section class="demo-panel demo-evidence" aria-labelledby="demo-evidence-title">
      <h2 id="demo-evidence-title">계정별 자료 접근제어 검증</h2>
      <p class="demo-subtle">별도 로컬 환경의 시험 계정 두 개에서 같은 검사를 양방향으로 실행했습니다.</p>
      <table class="demo-table">
        <caption>2026년 12월 4일 · 로컬 Docker MariaDB의 HTTP 응답</caption>
        <thead><tr><th scope="col">요청</th><th scope="col">본인 자료</th><th scope="col">다른 계정 자료</th></tr></thead>
        <tbody>
          <tr v-for="check in verification" :key="check.action">
            <th scope="row">{{ check.action }}</th><td>{{ check.owned }}</td><td>{{ check.other }}</td>
          </tr>
        </tbody>
      </table>
      <p class="demo-subtle">다른 계정의 계획은 목록에서 제외됐고, 거절 전후 상대 계정의 내보내기 내용은 생성 시각을 제외하고 같았습니다.</p>
      <p class="demo-subtle">2026년 12월 5일 운영 배포에서 비로그인 계획 목록 요청의 HTTP 401을 별도로 확인했습니다.</p>
      <ul class="demo-sources" aria-label="제출 버전 검증 소스">
        <li><a class="demo-link" :href="`${ownerQueries}#L64-L74`">계획의 소유자 조건</a></li>
        <li><a class="demo-link" :href="`${ownerQueries}#L119-L133`">할 일의 소유자 조건</a></li>
        <li><a class="demo-link" :href="authorizationChecks">양방향 검사 코드</a></li>
      </ul>
    </section>
  </main>
</template>

<style scoped>
.demo-width { width: min(100% - 2rem, 66rem); margin-inline: auto; }
.demo-header { border-bottom: 1px solid var(--line); background: var(--cotton); }
.demo-header-content { display: flex; gap: .6rem 1rem; flex-wrap: wrap; justify-content: space-between; align-items: center; padding-block: .8rem; }
.demo-identity { padding-inline: 0; }
.demo-login { min-height: 2.75rem; white-space: normal; text-decoration: none; }
.demo-body { display: grid; gap: 1rem; padding-block: 1rem 3rem; }
.demo-hero { border-radius: var(--radius); padding: clamp(1.2rem, 5vw, 3rem); color: #fffdf4; background: repeating-linear-gradient(0deg, #ffffff10 0 1px, transparent 1px 38px), #164536; }
.demo-label { color: #dcece1; font-size: .88rem; font-weight: 700; }
.demo-hero h1 { margin-block: .3rem .7rem; color: inherit; font-size: clamp(1.9rem, 5vw, 3.6rem); line-height: 1.15; letter-spacing: -.055em; }
.demo-intro { max-width: 46ch; color: #eff4eb; word-break: keep-all; }
.demo-nav { display: flex; flex-wrap: wrap; gap: .45rem; margin-top: 1.3rem; }
.demo-nav a { display: inline-flex; align-items: center; min-height: 2.75rem; border: 1px solid #a8c4b3; border-radius: .5rem; padding-inline: .7rem; color: #fffdf4; font-weight: 650; text-underline-offset: .2rem; }
.demo-nav a:hover { background: #32604d; }
.demo-nav a:focus-visible { outline-color: #f3e8ca; }
.demo-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 1rem; }
.demo-panel { min-width: 0; border: 1px solid var(--line); border-radius: var(--radius); padding: clamp(1rem, 3vw, 1.65rem); background: var(--white); }
.demo-panel[id], .demo-timeline li[id] { scroll-margin-top: 1rem; }
.demo-panel:target, .demo-timeline li:target { outline: 2px solid var(--focus); outline-offset: 3px; }
.demo-stage { color: var(--accent); font-size: .86rem; font-weight: 800; }
.demo-panel h2 { margin-block: .25rem .4rem; font-size: clamp(1.2rem, 3vw, 1.54rem); line-height: 1.35; letter-spacing: -.03em; }
.demo-subtle { color: var(--muted); font-size: .92rem; }
.demo-list, .demo-timeline, .demo-sources { list-style: none; padding: 0; }
.demo-list { margin-top: .85rem; }
.demo-list li { display: flex; flex-wrap: wrap; align-items: baseline; justify-content: space-between; gap: .25rem .85rem; padding: .58rem 0; border-top: 1px solid var(--line); }
.demo-list span { color: var(--muted); font-size: .88rem; white-space: nowrap; }
.demo-timeline { display: grid; gap: .65rem; margin-top: .85rem; }
.demo-timeline li { border-left: 3px solid #89b49b; border-radius: .25rem .55rem .55rem .25rem; padding: .55rem .75rem; background: var(--surface); }
.demo-meta { margin-bottom: .15rem; color: var(--accent); font-size: .84rem; font-weight: 750; }
.demo-metrics { display: flex; flex-wrap: wrap; gap: .45rem; margin-block: .8rem; }
.demo-metrics div { flex: 1 1 6rem; border-radius: .5rem; padding: .48rem .6rem; background: var(--surface); }
.demo-metrics dt { color: var(--muted); font-size: .83rem; }
.demo-metrics dd { font-size: 1.14rem; font-weight: 800; font-variant-numeric: tabular-nums; }
.demo-link { display: inline-flex; align-items: center; min-height: 2.75rem; gap: .3rem; margin-top: .45rem; color: var(--accent-dark); font-size: .91rem; font-weight: 720; text-underline-offset: .2rem; }
.demo-next { border-color: #b8cbbd; background: #f9fcf5; }
.demo-table { width: 100%; margin-block: .9rem; border-collapse: collapse; font-size: .88rem; }
.demo-table caption { padding-bottom: .45rem; color: var(--muted); text-align: left; }
.demo-table th, .demo-table td { padding: .55rem .4rem; border-bottom: 1px solid var(--line); text-align: start; word-break: keep-all; }
.demo-table thead { background: var(--surface); }
.demo-table td { font-weight: 730; font-variant-numeric: tabular-nums; }
.demo-evidence .demo-subtle + .demo-subtle { margin-top: .42rem; }
.demo-sources { display: flex; flex-wrap: wrap; gap: 0 1rem; }
@media (max-width: 640px) { .demo-grid { grid-template-columns: minmax(0, 1fr); } }
</style>
