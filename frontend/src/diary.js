export const priorities = { HIGH: '높음', MEDIUM: '보통', LOW: '낮음' }
export const tabs = [
  { id: 'plan', english: 'Plan', label: '계획', letter: 'P' },
  { id: 'do', english: 'Do', label: '실행', letter: 'D' },
  { id: 'see', english: 'See', label: '회고', letter: 'S' },
]

// The diary uses the same KST calendar wherever the browser runs.
const seoulCalendar = new Intl.DateTimeFormat('en-CA', {
  timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit',
  hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
})
export function localMinute(value = new Date()) {
  const parts = Object.fromEntries(seoulCalendar.formatToParts(new Date(value)).map(({ type, value }) => [type, value]))
  return `${parts.year}-${parts.month}-${parts.day}T${parts.hour}:${parts.minute}`
}
export function kstDate(value = new Date()) { return localMinute(value).slice(0, 10) }
export function dateToUtc(value) { return new Date(`${value}+09:00`).toISOString() }
export function shiftDate(value, offset) {
  const date = new Date(`${value}T00:00:00.000Z`)
  date.setUTCDate(date.getUTCDate() + offset)
  return date.toISOString().slice(0, 10)
}
export function thisWeek(value) {
  const day = new Date(`${value}T00:00:00.000Z`).getUTCDay()
  const start = shiftDate(value, -((day + 6) % 7))
  return ['월', '화', '수', '목', '금', '토', '일'].map((label, offset) => ({ day: shiftDate(start, offset), label }))
}
export function displayDate(value) {
  if (!value) return '—'
  const [year, month, day] = value.split('-')
  return `${year}.${month}.${day}`
}
export function displayTime(value) {
  if (!value) return '—'
  const [date, time] = localMinute(value).split('T')
  return `${displayDate(date)} ${time}`
}
export function minuteGap(start, end) {
  if (!start || !end) return null
  const difference = (Date.parse(`${end}+09:00`) - Date.parse(`${start}+09:00`)) / 60000
  return Number.isFinite(difference) && difference >= 0 ? Math.floor(difference) : null
}

class ApiError extends Error {
  constructor(status, message) {
    super(message)
    this.status = status
  }
}

let csrf = null
let sessionVersion = 0

export function resetCsrf() {
  csrf = null
  sessionVersion += 1
}

function checkSession(version) {
  if (version !== sessionVersion) throw new Error('로그인 상태가 바뀌었습니다.')
}

async function request(path, method, headers, body) {
  const response = await fetch(`/api${path}`, {
    method, headers, body, credentials: 'same-origin', cache: 'no-store',
  })
  if (response.status === 204) return null
  const isJson = (response.headers.get('content-type') || '').includes('json')
  const value = isJson ? await response.json() : null
  if (!response.ok) throw new ApiError(response.status, value?.message || `서버 요청을 완료하지 못했습니다. (${response.status})`)
  if (!isJson) {
    if (method !== 'GET') return null
    throw new Error('서버에서 데이터를 받지 못했습니다.')
  }
  return value
}

export async function call(path, method = 'GET', body) {
  const version = sessionVersion
  const headers = new Headers()
  const isForm = body instanceof URLSearchParams
  if (body !== undefined && !isForm) headers.set('Content-Type', 'application/json')
  if (method !== 'GET') {
    if (!csrf) {
      const token = await request('/auth/csrf', 'GET')
      checkSession(version)
      if (!token?.headerName || !token?.token) throw new Error('보안 확인을 시작하지 못했습니다.')
      csrf = token
    }
    headers.set(csrf.headerName, csrf.token)
  }
  try {
    const value = await request(path, method, headers, body === undefined || isForm ? body : JSON.stringify(body))
    checkSession(version)
    return value
  } catch (error) {
    if (version === sessionVersion && (error.status === 401 || error.status === 403)) csrf = null
    throw error
  }
}

export function query(values) {
  const parameters = new URLSearchParams()
  for (const [key, value] of Object.entries(values)) if (value) parameters.set(key, value)
  return parameters.size ? `?${parameters}` : ''
}
