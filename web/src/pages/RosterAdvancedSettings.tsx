import { useEffect, useRef, useState } from 'react'
import { readJson, asApiError } from '../api/http'
import type { StaffMember, Team } from '../api/types'
import type { components } from '../api/schema.gen'
import { useSessionManager } from '../session/SessionContext'
import { datesOf } from '../draft/requirementTemplate'
import { AppliedSummary } from '../ui/AppliedSummary'

type Allowance = components['schemas']['SupportAllowance']
export function RosterAdvancedSettings({ wardId, month }: { wardId: string; month: string }) {
  const manager = useSessionManager()
  const base = '/wards/' + encodeURIComponent(wardId)
  const [data, setData] = useState<{ staff: StaffMember[]; teams: Team[]; allowances: Allowance[]; limit: number; etag: string } | null>(null)
  const [limit, setLimit] = useState(5), [nurseId, setNurseId] = useState(''), [teamId, setTeamId] = useState('')
  const [start, setStart] = useState(month + '-01'), [end, setEnd] = useState(datesOf(month).at(-1)!)
  const [notice, setNotice] = useState(''), [busy, setBusy] = useState(false), [attempt, setAttempt] = useState(0)
  const [revoke, setRevoke] = useState<string | null>(null)
  const key = useRef(crypto.randomUUID())
  useEffect(() => {
    let live = true
    Promise.all([
      manager.authorizedFetch(base + '/staff').then(r => readJson<{ items: StaffMember[] }>(r)),
      manager.authorizedFetch(base + '/teams').then(r => readJson<{ items: Team[] }>(r)),
      manager.authorizedFetch(base + '/support-allowances').then(r => readJson<{ items: Allowance[] }>(r)),
      manager.authorizedFetch(base + '/consecutive-work-policy').then(async r => ({ value: await readJson<{ maxConsecutiveWorkDays: number }>(r), etag: r.headers.get('ETag')! })),
    ]).then(([staff, teams, allowances, policy]) => {
      if (live) { setData({ staff: staff.items, teams: teams.items, allowances: allowances.items, limit: policy.value.maxConsecutiveWorkDays, etag: policy.etag }); setLimit(policy.value.maxConsecutiveWorkDays) }
    }, () => { if (live) { setData(null); setNotice('설정을 불러오지 못했어요. 권한과 연결을 확인해 주세요.') } })
    return () => { live = false }
  }, [manager, base, attempt])
  const write = async (path: string, method: string, body?: unknown, headers?: Record<string, string>) => {
    setBusy(true); setNotice('')
    try {
      await readJson(await manager.authorizedFetch(base + path, { method, headers: { 'Content-Type': 'application/json', ...headers }, ...(body === undefined ? {} : { body: JSON.stringify(body) }) }))
      key.current = crypto.randomUUID(); setAttempt(n => n + 1); setNotice('저장했어요. 다음 자동배치부터 반영돼요. 이미 배치한 초안은 다시 자동배치해야 바뀌어요.'); setRevoke(null)
    } catch (e) {
      const error = asApiError(e)
      if (error.status === 401 || error.status === 403) setData(null)
      setNotice(error.status === 412 ? '다른 곳에서 정책이 바뀌었어요. 최신 설정을 조회해 주세요.' : '저장하지 못했어요. 입력값과 연결을 확인해 주세요.')
    } finally { setBusy(false) }
  }
  const monthAllowances = data?.allowances.filter(a => a.startDate <= datesOf(month).at(-1)! && a.endDate >= `${month}-01`) ?? []
  const ok = notice.startsWith('저장했어요')
  return <section className="page"><header className="toolbar"><div><h1>근무 규칙·지원근무</h1><p>모든 자동배치와 직접 배치에 서버가 적용하는 규칙이에요.</p></div>
    <button className="secondary" disabled={busy} onClick={() => setAttempt(n => n + 1)}>최신 설정 조회</button></header>
    {notice && <p role={ok ? 'status' : 'alert'} className={ok ? 'success' : 'error'}>{notice}</p>}
    {data && <AppliedSummary items={[`연속근무 최대 ${data.limit}일`, `${Number(month.slice(5, 7))}월 팀 간 지원 허용 ${monthAllowances.length}건`]}
      note="연속근무 규칙과 지원 허용은 서버의 필수 규칙이에요. 저장하면 다음 자동배치와 칸 직접 배치에 바로 적용돼요." />}
    {data && <fieldset disabled={busy}><legend className="sr-only">규칙·지원근무 입력</legend>
      <section className="card"><h2>연속근무 규칙</h2><form onSubmit={e => { e.preventDefault(); void write('/consecutive-work-policy', 'PUT', { maxConsecutiveWorkDays: limit }, { 'If-Match': data.etag }) }}>
        <label className="field">최대 연속근무 일수<input type="number" min={1} max={31} required value={limit} onChange={e => setLimit(Number(e.target.value))} /></label><button>규칙 저장</button>
      </form></section>
      <section className="card"><h2>팀 간 지원 허용</h2><form onSubmit={e => { e.preventDefault(); void write('/support-allowances', 'POST', { nurseId, teamId, startDate: start, endDate: end, shiftTypeIds: [] }, { 'Idempotency-Key': key.current }) }}>
        <label className="field">지원 간호사<select required value={nurseId} onChange={e => { setNurseId(e.target.value); key.current = crypto.randomUUID() }}><option value="">선택</option>{data.staff.filter(n => n.active).map(n => <option key={n.nurseId} value={n.nurseId}>{n.displayName}</option>)}</select></label>
        <label className="field">지원할 팀<select required value={teamId} onChange={e => { setTeamId(e.target.value); key.current = crypto.randomUUID() }}><option value="">선택</option>{data.teams.filter(t => t.teamId !== data.staff.find(n => n.nurseId === nurseId)?.team?.teamId).map(t => <option key={t.teamId} value={t.teamId}>{t.name}</option>)}</select></label>
        <label className="field">지원 시작일<input type="date" required value={start} onChange={e => { setStart(e.target.value); key.current = crypto.randomUUID() }} /></label>
        <label className="field">지원 종료일<input type="date" min={start} required value={end} onChange={e => { setEnd(e.target.value); key.current = crypto.randomUUID() }} /></label><button>지원 허용</button>
      </form>
      <details><summary>활성 지원 기록 · {data.allowances.length}건</summary><ul>{data.allowances.map(a => <li key={a.allowanceId}>{data.staff.find(n => n.nurseId === a.nurseId)?.displayName ?? '간호사'} · {data.teams.find(t => t.teamId === a.teamId)?.name ?? '팀'} · {a.startDate}~{a.endDate}<button className="secondary" onClick={() => setRevoke(a.allowanceId)}>철회</button></li>)}</ul></details>
      {revoke && <section aria-label="지원 철회 확인"><p>지원 허용을 철회할까요? 기존 초안은 다시 검토해야 해요.</p><button onClick={() => void write('/support-allowances/' + revoke + '/revoke', 'POST')}>확인하고 철회</button><button className="secondary" onClick={() => setRevoke(null)}>취소</button></section>}
      </section>
    </fieldset>}
  </section>
}
