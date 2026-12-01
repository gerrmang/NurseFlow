import { useEffect, useRef, useState } from 'react'
import type { components } from '../api/schema.gen'
import { ApiError, asApiError, readJson } from '../api/http'
import { errorMessage } from '../messages'
import { useSessionManager } from '../session/SessionContext'
import { useWard, WardPageStatus } from '../ui/WardLayout'

type Profile = components['schemas']['MyStaffProfile']
async function readProfile(response: Response): Promise<Profile> {
  const value = await readJson<Profile>(response)
  if (!value || typeof value.nurseId !== 'string' || typeof value.displayName !== 'string' ||
    typeof value.active !== 'boolean' || typeof value.linkedAccount !== 'boolean' || !value.profile ||
    !['MISSING', 'PENDING', 'CONFIRMED'].includes(value.profile.status) ||
    !(value.profile.hospitalJoinedOn === null || typeof value.profile.hospitalJoinedOn === 'string' && /^(?!0000)\d{4}-(0[1-9]|1[0-2])$/.test(value.profile.hospitalJoinedOn)) ||
    value.team != null && (typeof value.team.teamId !== 'string' || typeof value.team.name !== 'string')) throw new ApiError(0, 'INVALID_RESPONSE')
  return value
}
export function MyProfilePage({ wardId }: { wardId: string }) {
  const manager = useSessionManager()
  const { ward } = useWard()
  const [profile, setProfile] = useState<Profile>()
  const [month, setMonth] = useState('')
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [busy, setBusy] = useState(false)
  const [loading, setLoading] = useState(true)
  const [uncertain, setUncertain] = useState(false)
  const writeLock = useRef(false)
  const live = useRef(true)
  const [attempt, setAttempt] = useState(0)
  const path = `/wards/${encodeURIComponent(wardId)}/my-profile`
  useEffect(() => {
    if (!ward) return
    let active = true
    live.current = true
    manager.authorizedFetch(path).then(readProfile).then(p => {
      if (active) { setProfile(p); setMonth(p.profile.hospitalJoinedOn ?? ''); setLoading(false); setUncertain(false) }
    }, e => {
      const p = asApiError(e)
      if (active) { setProfile(undefined); setLoading(false); setError(errorMessage(p.code, p.status)) }
    })
    return () => { active = false; live.current = false }
  }, [manager, path, ward, attempt])
  const save = async () => {
    if (writeLock.current || loading || uncertain || !profile) return
    writeLock.current = true
    setBusy(true); setError(''); setNotice('')
    try {
      const p = await readProfile(await manager.authorizedFetch(path, { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ hospitalJoinedOn: month }) }))
      if (live.current) { setProfile(p); setMonth(p.profile.hospitalJoinedOn ?? ''); setNotice('병원 입사 연월을 저장했어요.') }
    } catch (e) {
      const p = asApiError(e)
      if (live.current) {
        if (p.status === 401 || p.status === 403 || p.code === 'WARD_NOT_FOUND') setProfile(undefined)
        setUncertain(true)
        setError(`${errorMessage(p.code, p.status)} 최신 정보를 확인한 뒤 다시 시도해 주세요.`)
      }
    } finally { writeLock.current = false; if (live.current) setBusy(false) }
  }
  return <main className="page profile-page"><h1>내 정보</h1><WardPageStatus />{error && <p role="alert" className="error">{error}</p>}{notice && <p role="status">{notice}</p>}{profile && <>
    <section className="card"><dl className="summary"><dt>이름</dt><dd>{profile.displayName}</dd><dt>카카오 계정</dt><dd>연결됨</dd><dt>병동</dt><dd>{ward?.wardName}</dd><dt>팀</dt><dd>{profile.team?.name ?? '미지정'}</dd></dl></section>
    <form className="card" onSubmit={e => { e.preventDefault(); void save() }}><h2>경력 정보</h2><p className="notice">병원 입사 연월을 입력해 주세요. 실제 경력은 관리자가 확인해요.</p><label className="field">병원 입사 연월<input type="month" required min="1950-01" disabled={busy || loading || uncertain} value={month} onChange={e => setMonth(e.target.value)} /></label><button disabled={busy || loading || uncertain || !/^\d{4}-(0[1-9]|1[0-2])$/.test(month) || month === profile.profile.hospitalJoinedOn}>{busy ? '저장 중…' : '저장'}</button></form>
  </>}{loading && ward && <p role="status">내 정보를 불러오고 있어요…</p>}{ward && <button className="secondary" disabled={busy || loading} onClick={() => { setError(''); setNotice(''); setLoading(true); setAttempt(a => a + 1) }}>최신 정보 조회</button>}</main>
}
