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

type Social = 'kakao' | 'google' | 'apple' | 'naver'

/**
 * Sign-in (who: every nurse and ward admin; why: reach their ward's roster).
 * The ID/password form signs in to the local demo runtime's fictional accounts; Kakao is the real login.
 * Google·Apple·Naver are placeholders until the server supports them.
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

  const social = (kind: Social) => {
    if (kind === 'kakao') { void start('kakao'); return }
    setErrorCode(null)
    setInfo(`${({ google: 'Google', apple: 'Apple', naver: '네이버' } as const)[kind]} 로그인은 곧 열려요. 지금은 아이디 또는 카카오로 로그인해 주세요.`)
  }

  const disabled = busy !== null || cookiesDisabled

  return (
    <main className="auth-page">
      <h1 className="sr-only">로그인</h1>
      <aside className="auth-hero" aria-label="NurseFlow 소개">
        <Brand light />
        <div className="auth-hero-copy">
          <p className="auth-eyebrow">병동 근무표 관리</p>
          <h2>규칙 확인은 시스템이,<br />근무표는 한 화면에서.</h2>
          <p>희망 오프 취합부터 자동 배치, 확정·공개까지. 관리자와 간호사가 같은 근무표를 봐요.</p>
        </div>
        <div className="auth-preview" aria-hidden="true">
          <div className="auth-preview-head"><span>12월 근무표</span><span className="auth-preview-pill">공개됨</span></div>
          <table>
            <thead><tr><th />{['월', '화', '수', '목', '금', '토', '일'].map(d => <th key={d}>{d}</th>)}</tr></thead>
            <tbody>{PREVIEW.map(([name, ...codes]) => <tr key={name}><th>{name}</th>{codes.map((code, i) => <td key={i}><ShiftChip code={code} /></td>)}</tr>)}</tbody>
          </table>
        </div>
        <ul className="auth-points">
          <li><strong>Night 다음날 Day 금지</strong> 같은 필수 규칙을 서버가 확인</li>
          <li><strong>초안은 비공개</strong>, 확정한 근무표만 간호사에게 공개</li>
        </ul>
      </aside>

      <section className="auth-panel" aria-label="로그인">
        <div className="auth-card">
          <div className="auth-mobile-brand"><Brand /></div>
          <header className="auth-card-head">
            <h2>다시 오신 걸 환영해요</h2>
            <p>병동 계정으로 로그인해 주세요.</p>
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

          <div className="auth-divider"><span>또는 간편 로그인</span></div>
          <div className="auth-social">
            <button type="button" className="social social-kakao" onClick={() => social('kakao')} disabled={disabled}><KakaoIcon />{busy === 'kakao' ? '카카오로 이동하는 중…' : '카카오로 시작하기'}</button>
            <button type="button" className="social social-google" onClick={() => social('google')} disabled={disabled}><GoogleIcon />Google로 계속하기</button>
            <button type="button" className="social social-apple" onClick={() => social('apple')} disabled={disabled}><AppleIcon />Apple로 계속하기</button>
            <button type="button" className="social social-naver" onClick={() => social('naver')} disabled={disabled}><NaverIcon />네이버로 계속하기</button>
          </div>

          <details className="auth-demo" open>
            <summary>시연 계정으로 바로 둘러보기</summary>
            <p>서버 없이 가상 병동(12월 공개 근무표, 1월 초안·희망 오프)을 둘러봐요. 자동배치·칸 수정·설정 변경·희망 오프 신청을 직접 해 볼 수 있고, 바꾼 내용은 서버에 저장되지 않아 새로고침하면 처음 상태로 돌아가요.</p>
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
function GoogleIcon() {
  return <svg width="20" height="20" viewBox="0 0 48 48" aria-hidden="true"><path fill="#FFC107" d="M43.6 20.5H42V20H24v8h11.3C33.7 32.7 29.2 36 24 36c-6.6 0-12-5.4-12-12s5.4-12 12-12c3.1 0 5.8 1.2 7.9 3.1l5.7-5.7C34 6.1 29.3 4 24 4 12.9 4 4 12.9 4 24s8.9 20 20 20 20-8.9 20-20c0-1.3-.1-2.4-.4-3.5z" /><path fill="#FF3D00" d="m6.3 14.7 6.6 4.8C14.7 15.1 19 12 24 12c3.1 0 5.8 1.2 7.9 3.1l5.7-5.7C34 6.1 29.3 4 24 4 16.3 4 9.7 8.3 6.3 14.7z" /><path fill="#4CAF50" d="M24 44c5.2 0 9.9-2 13.4-5.2l-6.2-5.2C29.2 35.1 26.7 36 24 36c-5.2 0-9.6-3.3-11.3-8l-6.5 5C9.5 39.6 16.2 44 24 44z" /><path fill="#1976D2" d="M43.6 20.5H42V20H24v8h11.3c-.8 2.2-2.2 4.2-4.1 5.6l6.2 5.2C37 39.2 44 34 44 24c0-1.3-.1-2.4-.4-3.5z" /></svg>
}
function AppleIcon() {
  return <svg width="20" height="20" viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M16.37 12.62c-.02-2.2 1.8-3.26 1.88-3.31-1.03-1.5-2.62-1.7-3.18-1.73-1.35-.14-2.64.8-3.33.8-.69 0-1.74-.78-2.87-.76-1.47.02-2.83.86-3.59 2.18-1.53 2.66-.39 6.59 1.1 8.75.73 1.05 1.6 2.24 2.73 2.2 1.1-.05 1.51-.71 2.84-.71 1.32 0 1.7.71 2.86.69 1.18-.02 1.93-1.07 2.65-2.13.84-1.22 1.18-2.4 1.2-2.46-.03-.01-2.3-.88-2.33-3.5zM14.2 6.16c.6-.73 1.01-1.75.9-2.76-.87.04-1.92.58-2.54 1.31-.56.64-1.05 1.67-.92 2.66.97.08 1.96-.49 2.56-1.21z" /></svg>
}
function NaverIcon() {
  return <svg width="18" height="18" viewBox="0 0 20 20" aria-hidden="true"><path fill="#fff" d="M13.56 10.7 6.17 0H0v20h6.44V9.3L13.83 20H20V0h-6.44z" /></svg>
}
