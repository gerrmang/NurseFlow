import { useEffect, useState } from 'react'
import { Link } from 'react-router'
import type { WardMembership } from '../api/types'
import { roleLabel } from '../messages'
import { useSessionManager, useSessionState } from '../session/SessionContext'
import { wardPath } from '../ui/WardNav'

/**
 * "더보기" tab (Figma L2-6): who is signed in and where, switching ward, and logout; admins also get every
 * ward screen that is not a tab on a phone (병동 설정 holds the settings screens), so none is reachable only through another page. Notification toggles,
 * help and app version have no server or page behind them yet and are left out.
 */
export function WardMorePage({ wardId }: { wardId: string }) {
  const manager = useSessionManager()
  const session = useSessionState()
  const user = session.status === 'signedIn' ? session.user : null
  const [ward, setWard] = useState<WardMembership | null>(null)
  useEffect(() => {
    let active = true
    manager.api.getWards().then(list => { if (active) setWard(list.items.find(item => item.wardId === wardId) ?? null) }, () => undefined)
    return () => { active = false }
  }, [manager, wardId])
  const admin = ward?.roles.includes('WARD_ADMIN') ?? false
  const adminLinks: [string, string][] = [
    ['settings', '병동 설정'],
    ['draft-roster', '근무표 만들기'],
    ['off-requests', '희망 오프 취합'],
    ['invitations', '초대 관리'],
  ]
  const chevron = <span className="ward-chevron" aria-hidden="true" />
  return (
    <main className="page ward-more">
      <h1 className="sr-only">더보기</h1>
      {user && <section className="card more-profile" aria-label="내 계정">
        <span className="more-avatar" aria-hidden="true">{[...user.displayName][0] ?? '·'}</span>
        <span className="more-profile-copy">
          <strong>{user.displayName}</strong>
          {ward && <span className="notice">{[ward.hospitalName, ward.wardName, ...ward.roles.map(roleLabel)].filter(Boolean).join(' · ')}</span>}
        </span>
      </section>}
      {admin && <section className="card" aria-label="병동 관리">
        <h2>병동 관리</h2>
        <ul className="more-list">{adminLinks.map(([section, label]) => <li key={section}><Link to={wardPath(wardId, section)}>{label}{chevron}</Link></li>)}</ul>
      </section>}
      <section className="card" aria-label="계정">
        <h2 className="sr-only">계정</h2>
        <ul className="more-list">
          <li><Link to="/wards" aria-label="병동 바꾸기 · 초대 링크로 가입"><span>병동 전환</span><span className="more-value">{ward?.wardName}</span>{chevron}</Link></li>
        </ul>
      </section>
      <section className="card" aria-label="로그아웃">
        <button type="button" className="link more-logout" onClick={() => void manager.logout()}>로그아웃</button>
      </section>
    </main>
  )
}
