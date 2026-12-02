import { useEffect, useState } from 'react'
import { Link } from 'react-router'
import { asApiError } from '../api/http'
import { createDraftApi, type ReadinessItem, type WardSetupReadiness } from '../draft/draftApi'
import { readinessTitle } from '../draft/flow'
import { errorMessage } from '../messages'
import { useSessionManager } from '../session/SessionContext'
import { wardPath } from '../ui/WardNav'

/** Where each readiness item is set up. Not every item has its own screen; those fall back to the closest one. */
const SETUP_PATH: Record<ReadinessItem['key'], string> = {
  SHIFT_TYPES: 'schedule-settings', WORK_RULES: 'schedule-settings', REQUIREMENTS: 'draft-roster', STAFF: 'staff', TEAM_SENIORS: 'staff',
  OFF_REQUEST_POLICY: 'off-requests', PENDING_OFF_REQUESTS: 'off-requests', TARGET_HOURS: 'holiday-settings', HOLIDAY_CALENDAR: 'holiday-settings',
  NIGHT_POLICY: 'night-settings', NIGHT_DEDICATED: 'night-settings',
}
const STATUS: Record<ReadinessItem['status'], { label: string; tone: string }> = {
  COMPLETE: { label: '완료', tone: '' }, DEFAULT: { label: '기본값', tone: ' badge-muted' }, WARNING: { label: '확인 필요', tone: ' badge-warning' }, MISSING: { label: '미설정', tone: ' badge-warning' },
}
const SCREENS: [string, string, string][] = [
  ['schedule-settings', '근무 설정', '근무 유형 · 근무 규칙'],
  ['holiday-settings', '휴일 · 목표시간', '병동 달력과 월 목표 시간'],
  ['night-settings', 'Night 설정', 'Night 정책 · 전담 · SOF'],
  ['off-requests', '희망 오프 정책', '월 한도 · 마감일'],
  ['staff', '팀 · 간호사', '팀 구성 · 경력순 · 선임'],
  ['invitations', '초대 관리', '간호사·관리자 초대 링크'],
]

type Load = { status: 'loading' } | { status: 'ready'; value: WardSetupReadiness } | { status: 'error'; message: string } | { status: 'forbidden' }

/**
 * Ward settings home (Figma L3-1): how ready the ward is to make a roster, each item with its state and the
 * screen that sets it, so an admin setting up a new ward knows what is left and where to go next.
 */
export function WardSettingsPage({ wardId }: { wardId: string }) {
  const manager = useSessionManager()
  const [api] = useState(() => createDraftApi((path, init) => manager.authorizedFetch(path, init), wardId))
  const [load, setLoad] = useState<Load>({ status: 'loading' })
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    let active = true
    api.readiness().then(value => { if (active) setLoad({ status: 'ready', value }) }, (error: unknown) => {
      const problem = asApiError(error)
      if (active) setLoad(problem.status === 403 ? { status: 'forbidden' } : { status: 'error', message: errorMessage(problem.code, problem.status) })
    })
    return () => { active = false }
  }, [api, attempt])
  const ready = load.status === 'ready' ? load.value : null
  const chevron = <span className="ward-chevron" aria-hidden="true" />
  return <main className="page ward-settings">
    <header className="page-header"><h1>병동 설정</h1></header>
    {load.status === 'loading' && <p role="status">준비 상태를 확인하고 있어요…</p>}
    {load.status === 'error' && <section className="card"><p role="alert" className="error">{load.message}</p>
      <div className="actions"><button type="button" className="secondary" onClick={() => { setLoad({ status: 'loading' }); setAttempt(n => n + 1) }}>다시 시도</button></div></section>}
    {/* A nurse who opens this address gets no admin screens to try: only the way back to the ward. */}
    {load.status === 'forbidden' && <section className="card"><p role="alert" className="error">병동 관리자만 설정을 볼 수 있어요.</p>
      <div className="actions"><Link className="button secondary" to={wardPath(wardId, 'home')}>병동 홈으로</Link></div></section>}
    {ready && <>
      <section className={`card settings-progress${ready.ready ? '' : ' settings-progress-blocked'}`} aria-label="근무표 만들 준비">
        <div className="settings-progress-head"><h2>근무표 만들 준비</h2><strong>{ready.totalCount}개 중 {ready.completedCount}개 완료</strong></div>
        <progress max={ready.totalCount} value={ready.completedCount} aria-label="완료한 설정" />
        <p className="notice">{ready.ready ? '자동 배치를 시작할 수 있어요. 기본값으로 둔 항목은 필요할 때 바꿔 주세요.' : '빠진 설정이 있으면 자동 배치를 시작할 수 없어요.'}</p>
      </section>
      <ul className="card settings-list" aria-label="준비 항목">{ready.items.map(item => <li key={item.key}>
        <Link to={wardPath(wardId, SETUP_PATH[item.key] ?? 'schedule-settings')}>
          <span className="settings-row-copy"><strong>{readinessTitle[item.key] ?? item.key}</strong><span className="notice">{item.message}</span></span>
          <span className={`badge${STATUS[item.status].tone}`}>{STATUS[item.status].label}</span>{chevron}
        </Link>
      </li>)}</ul>
    </>}
    {load.status !== 'forbidden' && <section className="card" aria-label="설정 화면">
      <h2>설정 화면</h2>
      <ul className="more-list settings-screens">{SCREENS.map(([section, label, hint]) => <li key={section}>
        <Link to={wardPath(wardId, section)}><span className="settings-row-copy"><span>{label}</span><span className="notice">{hint}</span></span>{chevron}</Link>
      </li>)}</ul>
    </section>}
  </main>
}
