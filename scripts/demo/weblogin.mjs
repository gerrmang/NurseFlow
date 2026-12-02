import assert from 'node:assert/strict';
import { webCallback, webOrigin } from './runtime.mjs';

const cookieOf = (response, name) => response.headers.getSetCookie()
  .map(c => c.split(';')[0]).find(c => c.startsWith(`${name}=`));

/**
 * Walks the web app's real login flow without a browser: the server issues state/nonce and the browser-binding
 * cookie, the fictional login page picks an account and redirects to the web callback, and the server exchanges
 * the code with the fictional token endpoint. Headers are what the web app sends through the Vite proxy.
 * Returns the server's ward list for the signed-in account.
 */
export async function webLogin(baseUrl, subject) {
  const headers = { 'content-type': 'application/json', 'x-nurseflow-client': 'web', origin: webOrigin };
  const start = await fetch(`${baseUrl}/api/v1/auth/web/kakao/authorization`, {
    method: 'POST', headers, body: JSON.stringify({ redirectUri: webCallback }),
  });
  assert.equal(start.status, 200, '웹 로그인 시작 실패');
  const binding = cookieOf(start, 'nf_kakao_login');
  const { authorizationUrl } = await start.json();
  const page = await (await fetch(authorizationUrl)).text();
  assert.match(page, /가상 로그인/);
  const select = new URL(authorizationUrl);
  select.pathname = '/authorize/select';
  select.searchParams.set('account', subject);
  const chosen = await fetch(select, { redirect: 'manual' });
  assert.equal(chosen.status, 302, '가상 계정 선택 실패');
  const back = new URL(chosen.headers.get('location'));
  assert.equal(`${back.origin}${back.pathname}`, webCallback);
  const session = await fetch(`${baseUrl}/api/v1/auth/web/kakao/code`, {
    method: 'POST', headers: { ...headers, cookie: binding },
    body: JSON.stringify({ code: back.searchParams.get('code'), state: back.searchParams.get('state') }),
  });
  assert.equal(session.status, 200, '웹 로그인 코드 교환 실패');
  assert.ok(cookieOf(session, 'nf_refresh'), '웹 세션 쿠키가 없습니다.');
  const { accessToken, user } = await session.json();
  const wards = await (await fetch(`${baseUrl}/api/v1/wards`, { headers: { authorization: `Bearer ${accessToken}` } })).json();
  return { user, wards: wards.items };
}
