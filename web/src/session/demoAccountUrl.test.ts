import { describe, expect, it } from 'vitest'
import { demoAccountUrl } from './SessionManager'

describe('demoAccountUrl', () => {
  it('picks the fictional account directly on the local demo provider', () => {
    const url = new URL(demoAccountUrl('http://127.0.0.1:5000/authorize?client_id=b6-fictional-only&state=s&nonce=n', 'nurse-a2'))
    expect(url.pathname).toBe('/authorize/select')
    expect(url.searchParams.get('account')).toBe('nurse-a2')
    expect(url.searchParams.get('state')).toBe('s')
  })

  it('refuses the ID/password shortcut against real Kakao', () => {
    expect(() => demoAccountUrl('https://kauth.kakao.com/oauth/authorize?client_id=real&state=s', 'admin'))
      .toThrowError('PASSWORD_LOGIN_UNAVAILABLE')
  })
})
