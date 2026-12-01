import { useEffect, useState } from 'react'
import { Link } from 'react-router'
import type { WardMembership } from '../api/types'
import { useSessionManager } from '../session/SessionContext'
import { WardNav, wardPath } from '../ui/WardNav'

/** "더보기" tab: every ward screen that is not a bottom tab, so none is reachable only through another page. */
export function WardMorePage({ wardId }: { wardId: string }) {
  const manager = useSessionManager()
  const [ward, setWard] = useState<WardMembership | null>(null)
  useEffect(() => {
    let active = true
    manager.api.getWards().then(list => { if (active) setWard(list.items.find(item => item.wardId === wardId) ?? null) }, () => undefined)
    return () => { active = false }
  }, [manager, wardId])
  const admin = ward?.roles.includes('WARD_ADMIN') ?? false
  const adminLinks: [string, string][] = [
    ['draft-roster', '근무표 만들기'],
    ['schedule-settings', '근무 설정 · 근무 형태'],
    ['holiday-settings', '휴일 · 목표시간'],
    ['night-settings', 'Night 정책 · 전담'],
    ['invitations', '초대 관리'],
  ]
  return (
    <div className="ward-shell">
      <main className="page ward-more">
        <header className="toolbar"><h1>더보기</h1></header>
        {admin && <section className="card" aria-label="병동 관리">
          <h2>병동 관리</h2>
          <ul className="more-list">{adminLinks.map(([section, label]) => <li key={section}><Link to={wardPath(wardId, section)}>{label}<span className="ward-chevron" aria-hidden="true" /></Link></li>)}</ul>
        </section>}
        <section className="card" aria-label="계정">
          <h2>계정</h2>
          <ul className="more-list">
            <li><Link to="/wards">병동 바꾸기 · 초대 링크로 가입<span className="ward-chevron" aria-hidden="true" /></Link></li>
            <li><button type="button" className="link" onClick={() => void manager.logout()}>로그아웃</button></li>
          </ul>
        </section>
      </main>
      <WardNav wardId={wardId} current="more" />
    </div>
  )
}
