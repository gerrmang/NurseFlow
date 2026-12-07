import { useState, type FormEvent } from 'react'
import { Link, Navigate, useLocation } from 'react-router'
import { asApiError } from '../api/http'
import { RestoreNotice } from '../invite/InviteWidgets'
import { cookiesDisabledMessage, errorMessage, noticeMessage } from '../messages'
import { useSessionManager, useSessionState } from '../session/SessionContext'
import { SessionStatusView } from './SessionStatusView'
import { AUTO_OPEN_WARD } from './WardsPage'
import { Brand } from '../ui/Brand'
import { ShiftChip } from '../ui/ShiftChip'
import { enterDemo, type DemoRole } from '../demo/demoMode'

/**
 * Fictional demo accounts. They open the in-browser demo mode (src/demo), which needs no server and
 * saves nothing. Any password works; nothing real is stored.
 */
export const DEMO_ACCOUNTS = [
  { id: 'admin', role: 'admin', label: '병동 관리자', hint: '근무표 작성·확정·공개' },
  { id: 'nurse-a2', role: 'nurse', label: '간호사 이하늘', hint: '내 근무·희망 오프' },
] as const satisfies readonly { id: string; role: DemoRole; label: string; hint: string }[]

const PREVIEW = [
  ['김하늘', 'D', 'D', 'E', 'E', 'N', 'OF', 'OF'],
  ['이서준', 'E', 'N', 'N', 'OF', 'D', 'D', 'E'],
  ['박지민', 'N', 'OF', 'D', 'D', 'E', 'E', 'N'],
  ['최유나', 'OF', 'D', 'E', 'N', 'N', 'OF', 'D'],
]

/**
 * Sign-in (who: every nurse and ward admin; why: reach their ward's roster).
 * The ID/password form signs in to the local demo runtime's fictional accounts; Kakao is the real login.
 */
export function LoginPage() {
  const manager = useSessionManager()
  const state = useSessionState()
  const location = useLocation()
  const [busy, setBusy] = useState<string | null>(null)
  const [errorCode, setErrorCode] = useState<string | null>(null)
  const [info, setInfo] = useState<string | null>(null)
  const [loginId, setLoginId] = useState('')
  const [password, setPassword] = useState('')

  if (state.status === 'signedIn') return <Navigate to="/wards" replace state={AUTO_OPEN_WARD} />
  if (state.status !== 'signedOut') return <SessionStatusView />

  const routeNotice = (location.state as { notice?: string } | null)?.notice
  const notice = routeNotice ?? state.notice
  const cookiesDisabled = typeof navigator !== 'undefined' && navigator.cookieEnabled === false

  const start = async (key: string) => {
    setBusy(key)
    setErrorCode(null)
    setInfo(null)
    try {
      await manager.beginKakaoLogin()
    } catch (error) {
      setErrorCode(asApiError(error).code)
      setBusy(null)
    }
  }

  const startDemo = (key: string, role: DemoRole) => {
    setBusy(key)
    setErrorCode(null)
    setInfo(null)
    enterDemo(role)
    void manager.restore()
  }

  const submit = (event: FormEvent) => {
    event.preventDefault()
    const id = loginId.trim().toLowerCase()
    const account = DEMO_ACCOUNTS.find(item => item.id === id || item.id.replace('nurse-', '') === id)
    if (!account || password.length === 0) { setInfo(null); setErrorCode('UNKNOWN_DEMO_ACCOUNT'); return }
    startDemo('form', account.role)
  }

  const disabled = busy !== null || cookiesDisabled

  return (
    <main className="auth-page">
      <h1 className="sr-only">로그인</h1>
      <aside className="auth-hero" aria-label="NurseFlow 소개">
        <Brand light />
        <div className="auth-hero-copy">
          <h2>병동 근무표</h2>
          <p>희망 오프를 모으고, 초안을 짜고, 확정한 근무표를 간호사에게 공개해요.</p>
        </div>
        <div className="auth-preview" aria-hidden="true">
          <div className="auth-preview-head"><span>12월 근무표</span><span>예시</span></div>
          <table>
            <thead><tr><th />{['월', '화', '수', '목', '금', '토', '일'].map(d => <th key={d}>{d}</th>)}</tr></thead>
            <tbody>{PREVIEW.map(([name, ...codes]) => <tr key={name}><th>{name}</th>{codes.map((code, i) => <td key={i}><ShiftChip code={code} /></td>)}</tr>)}</tbody>
          </table>
        </div>
        <p className="auth-hero-foot">계정은 병동 관리자가 보낸 초대 링크로 만들어요.</p>
      </aside>

      <section className="auth-panel" aria-label="로그인">
        <div className="auth-card">
          <div className="auth-mobile-brand"><Brand /></div>
          <header className="auth-card-head">
            <h2>로그인</h2>
          </header>
          <RestoreNotice />
          {notice && !errorCode && !info && <p role="status" className="notice">{noticeMessage(notice)}</p>}
          {errorCode && <p role="alert" className="error">{errorMessage(errorCode)}</p>}
          {info && <p role="status" className="auth-info">{info}</p>}
          {cookiesDisabled && <p role="alert" className="error">{cookiesDisabledMessage}</p>}

          <form className="auth-form" onSubmit={submit} noValidate>
            <label className="auth-field">
              <span>아이디</span>
              <input name="username" autoComplete="username" placeholder="아이디를 입력하세요" value={loginId} onChange={e => setLoginId(e.target.value)} disabled={disabled} />
            </label>
            <label className="auth-field">
              <span>비밀번호</span>
              <input name="password" type="password" autoComplete="current-password" placeholder="비밀번호를 입력하세요" value={password} onChange={e => setPassword(e.target.value)} disabled={disabled} />
            </label>
            <div className="auth-row">
              <label className="auth-remember"><input type="checkbox" defaultChecked /> 로그인 상태 유지</label>
              <button type="button" className="link auth-forgot" onClick={() => { setErrorCode(null); setInfo('비밀번호 찾기는 병동 관리자에게 문의해 주세요.') }}>비밀번호 찾기</button>
            </div>
            <button type="submit" className="auth-submit" disabled={disabled}>{busy === 'form' ? '로그인하는 중…' : '로그인'}</button>
          </form>

          <div className="auth-divider"><span>또는</span></div>
          <button type="button" className="social social-kakao" onClick={() => void start('kakao')} disabled={disabled}><KakaoIcon />{busy === 'kakao' ? '카카오로 이동하는 중…' : '카카오로 시작하기'}</button>

          <details className="auth-demo" open>
            <summary>시연 계정으로 둘러보기</summary>
            <p>가상 병동에서 12월 공개 근무표와 1월 초안을 직접 만져 볼 수 있어요. 바꾼 내용은 저장되지 않고, 새로고침하면 처음으로 돌아가요.</p>
            <div className="auth-demo-list">
              {DEMO_ACCOUNTS.map(account => (
                <button key={account.id} type="button" className="secondary" disabled={disabled} onClick={() => startDemo(`demo:${account.id}`, account.role)}>
                  <strong>{account.label}</strong><span>{busy === `demo:${account.id}` ? '들어가는 중…' : `${account.id} · ${account.hint}`}</span>
                </button>
              ))}
            </div>
          </details>

          <p className="auth-foot">처음이신가요? <Link to="/invite">초대 링크로 가입하기</Link></p>
        </div>
      </section>
    </main>
  )
}

function KakaoIcon() {
  return <svg width="20" height="20" viewBox="0 0 20 20" aria-hidden="true"><path d="M10 3.33C5.86 3.33 2.5 5.94 2.5 9.17c0 2.08 1.38 3.9 3.47 4.94l-.72 2.63c-.07.24.2.42.4.29l3.14-2.08c.39.04.79.05 1.21.05 4.14 0 7.5-2.61 7.5-5.83S14.14 3.33 10 3.33z" fill="#191600" /></svg>
}
