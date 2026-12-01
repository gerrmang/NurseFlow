import { useEffect, useState } from 'react'
import { Link } from 'react-router'
import { createDraftApi, type WardSetupReadiness } from '../draft/draftApi'
import { asApiError } from '../api/http'
import { errorMessage } from '../messages'
import { useSessionManager } from '../session/SessionContext'
import { useWard, WardPageStatus } from '../ui/WardLayout'

export function SetupPage({ wardId }: { wardId: string }) {
  const { ward } = useWard()
  const manager = useSessionManager()
  const [readiness, setReadiness] = useState<WardSetupReadiness>()
  const [error, setError] = useState<string>()
  const [attempt, setAttempt] = useState(0)
  const admin = ward?.roles.includes('WARD_ADMIN') === true
  useEffect(() => {
    if (!admin) return
    let active = true
    createDraftApi(manager.authorizedFetch.bind(manager), wardId).readiness().then(r => { if (active) setReadiness(r) }, e => { const p = asApiError(e); if (active) setError(errorMessage(p.code, p.status)) })
    return () => { active = false }
  }, [admin, manager, wardId, attempt])
  const paths: Record<string, string> = { SHIFT_TYPES: 'schedule-settings', REQUIREMENTS: 'schedule-settings?tab=demand', STAFF: 'staff', TEAM_SENIORS: 'staff', WORK_RULES: 'policies/rules', NIGHT_POLICY: 'policies/night', NIGHT_DEDICATED: 'policies/night#rotation', OFF_REQUEST_POLICY: 'off-requests', PENDING_OFF_REQUESTS: 'off-requests', HOLIDAY_CALENDAR: 'holiday-settings', TARGET_HOURS: 'holiday-settings' }
  const labels = { COMPLETE: '완료', DEFAULT: '기본값', MISSING: '미설정', WARNING: '확인 필요' }
  return <main className="page setup-page"><h1>병동 설정</h1><WardPageStatus />{ward && !admin && <p role="alert">관리자만 볼 수 있어요.</p>}{admin && <>
    {error && <p role="alert">{error}</p>}
    <button className="secondary compact-button" onClick={() => { setError(undefined); setReadiness(undefined); setAttempt(a => a + 1) }}>최신 상태 확인</button>
    {readiness ? <><section className="setup-progress"><h2>근무표 만들 준비</h2><p>{readiness.totalCount}개 중 {readiness.completedCount}개 완료</p><progress max={Math.max(1, readiness.totalCount)} value={readiness.completedCount} /><p>{readiness.ready ? '필수 설정이 준비됐어요.' : '빠진 필수 설정을 확인해 주세요.'}</p></section>
      <section className="card">{readiness.items.map(item => {
        const content = <><div><p>{item.message}</p></div><span className={`badge badge-${item.status.toLowerCase()}`}>{labels[item.status]}</span></>
        return paths[item.key] ? <Link className="menu-row readiness-row" key={item.key} to={`/wards/${encodeURIComponent(wardId)}/${paths[item.key]}`}>{content}<span>›</span></Link> : <div className="menu-row readiness-row" key={item.key}>{content}</div>
      })}</section></> : !error && <p role="status">설정 상태를 불러오고 있어요…</p>}
    <section className="card"><Link className="menu-row" to={`/wards/${encodeURIComponent(wardId)}/schedule-settings`}>근무 유형 · 필요 인원<span>›</span></Link><Link className="menu-row" to={`/wards/${encodeURIComponent(wardId)}/holiday-settings`}>달력과 월 목표 시간<span>›</span></Link></section>
    <section className="card"><h2>인력 기준</h2>{[['경력 기준 · 직급', 'career'], ['팀 간 지원 허용', 'support'], ['편성 대상 · 시연 모드', 'eligibility']].map(([label, kind]) => <Link className="menu-row" key={kind} to={`/wards/${encodeURIComponent(wardId)}/policies/${kind}`}>{label}<span>›</span></Link>)}</section>
  </>}</main>
}
