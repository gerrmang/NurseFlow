import { Link } from 'react-router'
import { useSessionManager, useSessionState } from '../session/SessionContext'
import { useWard, WardPageStatus } from '../ui/WardLayout'

export function MorePage({ wardId }: { wardId: string }) {
  const { ward } = useWard()
  const manager = useSessionManager()
  const session = useSessionState()
  const admin = ward?.roles.includes('WARD_ADMIN') === true
  const base = `/wards/${encodeURIComponent(wardId)}`
  return <main className="page more-page"><h1>더보기</h1><WardPageStatus />{ward && <>
    <section className="card profile-card"><span className="staff-avatar">{session.status === 'signedIn' ? session.user.displayName.slice(0, 1) : ''}</span><div><h2>{session.status === 'signedIn' ? session.user.displayName : ''}</h2><p>{ward.hospitalName} · {ward.wardName} · {admin ? '관리자' : '간호사'}</p></div></section>
    <section className="card">{(admin ? [['병동 설정', 'setup'], ['승인 부재 (연차 · 반차)', 'schedule-settings?tab=absences'], ['초대 관리', 'invitations']] : [['내 정보', 'profile']]).map(([label, route]) => <Link key={route} className="menu-row" to={`${base}/${route}`}>{label}<span>›</span></Link>)}</section>
    <section className="card"><Link className="menu-row" to="/wards">병동 전환<span>{ward.wardName} ›</span></Link></section>
    <section className="card"><button className="link" onClick={() => void manager.logout()}>로그아웃</button></section>
  </>}</main>
}
