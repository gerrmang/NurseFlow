import http from 'node:http';
import net from 'node:net';
import { generateKeyPairSync, randomBytes, sign } from 'node:crypto';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { access } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import { createApi, DemoError } from './api.mjs';
import { adminAccount, nurseAccounts } from './data.mjs';

const directory = path.dirname(fileURLToPath(import.meta.url));
const audience = 'b6-fictional-only';
const nonce = 'b6-fictional-nonce';
/** The web dev server's fixed address (web/vite.config.ts uses strictPort 5173) and its Kakao callback route. */
export const webOrigin = 'http://localhost:5173';
export const webCallback = `${webOrigin}/auth/kakao/callback`;

/** Accounts offered on the fictional login page: the admin and each linked nurse. */
export const loginChoices = [
  { subject: adminAccount.subject, label: `${adminAccount.label} (관리자 화면)` },
  ...nurseAccounts.map(a => ({ subject: a.subject, label: `${a.nurse} (간호사 화면)` })),
];
const nicknames = new Map(loginChoices.map(c => [c.subject, c.label.replace(/ \(.*\)$/, '')]));
const escapeHtml = value => String(value).replace(/[&<>"']/g, c => `&#${c.charCodeAt(0)};`);

async function readForm(req) {
  let body = '';
  for await (const chunk of req) {
    body += chunk;
    if (body.length > 16_384) throw new Error('too large');
  }
  return new URLSearchParams(body);
}

async function listen(server, port) {
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(port, '127.0.0.1', resolve);
  });
  return server.address().port;
}

/** Owns only the Java process and JWKS server it creates. No file DB or external endpoints. */
export async function startRuntime({ jar, port = 18096, javaHome = process.env.JAVA_HOME, signal }) {
  if (!Number.isInteger(port) || port < 1024 || port > 65535) throw new DemoError('포트는 1024~65535 정수여야 합니다.');
  await access(jar).catch(() => { throw new DemoError('backend bootJar가 없습니다. run.ps1로 먼저 빌드하세요.'); });
  // Fail before launching Java when the requested port is already in use.
  const probe = net.createServer();
  try { await listen(probe, port); } catch { throw new DemoError('시연 서버 포트가 사용 중입니다. 다른 포트를 지정하세요.'); }
  await new Promise(resolve => probe.close(resolve));
  const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const jwk = { ...publicKey.export({ format: 'jwk' }), kid: 'b6-fictional', alg: 'RS256', use: 'sig' };
  /**
   * Stands in for Kakao's authorize and token endpoints so the web app's real login flow (server-owned state,
   * nonce and browser binding) works locally with fictional accounts. Codes are single use, short lived, bound
   * to the exact web callback and the nonce the server sent, and kept in memory only.
   */
  const codes = new Map();
  const provider = http.createServer(async (req, res) => {
    const url = new URL(req.url, 'http://127.0.0.1');
    const reply = (status, type, body, headers = {}) => {
      res.writeHead(status, { 'content-type': type, 'cache-control': 'no-store', ...headers });
      res.end(body);
    };
    if (req.method === 'GET' && url.pathname === '/jwks') {
      return reply(200, 'application/json', JSON.stringify({ keys: [jwk] }));
    }
    if (req.method === 'GET' && (url.pathname === '/authorize' || url.pathname === '/authorize/select')) {
      const q = url.searchParams;
      if (q.get('response_type') !== 'code' || q.get('client_id') !== audience || q.get('redirect_uri') !== webCallback ||
          !q.get('state') || !q.get('nonce')) {
        return reply(400, 'text/plain; charset=utf-8', '가상 로그인 요청이 올바르지 않습니다.');
      }
      if (url.pathname === '/authorize/select') {
        const subject = q.get('account');
        if (!nicknames.has(subject)) return reply(400, 'text/plain; charset=utf-8', '알 수 없는 가상 계정입니다.');
        const code = randomBytes(24).toString('base64url');
        codes.set(code, { subject, nonce: q.get('nonce'), expiresAt: Date.now() + 120_000 });
        const back = new URL(webCallback);
        back.searchParams.set('code', code);
        back.searchParams.set('state', q.get('state'));
        return reply(302, 'text/plain; charset=utf-8', '', { location: back.toString() });
      }
      const links = loginChoices.map(choice => {
        const next = new URLSearchParams(q);
        next.set('account', choice.subject);
        return `<li><a href="/authorize/select?${escapeHtml(next.toString())}">${escapeHtml(choice.label)}</a></li>`;
      }).join('');
      return reply(200, 'text/html; charset=utf-8', `<!doctype html><html lang="ko"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>가상 로그인</title>
<style>body{font-family:system-ui,sans-serif;max-width:28rem;margin:3rem auto;padding:0 1rem;color:#1f2937}
li{margin:.6rem 0}a{display:block;padding:.8rem 1rem;border:1px solid #cbd5e1;border-radius:.6rem;text-decoration:none;color:inherit}
a:hover{background:#f1f5f9}p{color:#b45309}</style></head><body>
<h1>NurseFlow 가상 로그인</h1><p>로컬 시연 전용입니다. 실제 Kakao 계정이 아닌 가상 계정으로 로그인합니다.</p>
<ul style="list-style:none;padding:0">${links}</ul></body></html>`);
    }
    if (req.method === 'POST' && url.pathname === '/token') {
      let form;
      try { form = await readForm(req); } catch { return reply(400, 'application/json', '{"error":"invalid_request"}'); }
      const grant = codes.get(form.get('code') ?? '');
      codes.delete(form.get('code') ?? '');
      if (!grant || grant.expiresAt < Date.now() || form.get('grant_type') !== 'authorization_code' ||
          form.get('client_id') !== audience || form.get('redirect_uri') !== webCallback) {
        return reply(400, 'application/json', '{"error":"invalid_grant"}');
      }
      return reply(200, 'application/json', JSON.stringify({ id_token: idToken(grant.subject, grant.nonce), token_type: 'bearer' }));
    }
    reply(404, 'text/plain', '');
  });
  const providerPort = await listen(provider, 0);
  const issuer = `http://127.0.0.1:${providerPort}`;
  const baseUrl = `http://127.0.0.1:${port}`;
  // Do not inherit existing Spring/NurseFlow/profile/proxy/JVM options from the user's environment.
  const env = Object.fromEntries(Object.entries(process.env).filter(([name]) =>
    /^(PATH|SystemRoot|WINDIR|TEMP|TMP|HOME|USERPROFILE|LOCALAPPDATA|JAVA_HOME)$/i.test(name)));
  env.NURSEFLOW_SESSION_SECRET = randomBytes(48).toString('base64url');
  const java = javaHome ? path.join(javaHome, 'bin', process.platform === 'win32' ? 'java.exe' : 'java') : 'java';
  const child = spawn(java, ['-jar', path.resolve(jar),
    '--spring.config.location=classpath:/application.yml', '--spring.profiles.active=',
    '--spring.datasource.url=jdbc:h2:mem:b6_fictional;DB_CLOSE_DELAY=-1',
    '--spring.datasource.username=sa', '--spring.datasource.password=',
    `--server.port=${port}`, '--server.address=127.0.0.1',
    `--nurseflow.auth.kakao.issuer=${issuer}`, `--nurseflow.auth.kakao.jwk-set-uri=${issuer}/jwks`,
    `--nurseflow.auth.kakao.audiences=${audience}`,
    // Web login against the fictional provider above; the web dev server forwards /api here.
    `--nurseflow.auth.kakao.rest-api-key=${audience}`, `--nurseflow.auth.kakao.redirect-uris=${webCallback}`,
    `--nurseflow.auth.kakao.authorize-uri=${issuer}/authorize`, `--nurseflow.auth.kakao.token-uri=${issuer}/token`,
    `--nurseflow.hospital.dataset.path=${path.join(directory, 'hospitals-fictional.csv')}`,
    '--nurseflow.hospital.dataset.bundled=false', '--nurseflow.hospital.dataset.min-rows=1',
    '--logging.level.root=ERROR', '--spring.main.banner-mode=off',
  ], { cwd: directory, env, windowsHide: true, stdio: ['ignore', 'ignore', 'ignore'] });
  let launchFailed = false;
  child.on('error', () => { launchFailed = true; });
  let stopped = false;
  async function stop() {
    if (stopped) return;
    stopped = true;
    if (child.exitCode === null && child.signalCode === null && !launchFailed) {
      const exited = once(child, 'exit');
      child.kill();
      const ended = await Promise.race([exited.then(() => true), delay(5_000, undefined, { ref: false }).then(() => false)]);
      if (!ended) { child.kill('SIGKILL'); await exited; }
    }
    provider.closeAllConnections();
    await new Promise(resolve => provider.close(resolve));
  }
  function idToken(subject, tokenNonce = nonce) {
    const now = Math.floor(Date.now() / 1000);
    const header = Buffer.from(JSON.stringify({ alg: 'RS256', kid: jwk.kid })).toString('base64url');
    const payload = Buffer.from(JSON.stringify({ iss: issuer, sub: `b6-fictional-${subject}`, aud: audience,
      iat: now, exp: now + 300, nonce: tokenNonce, nickname: nicknames.get(subject) ?? 'B6 가상 사용자' }))
      .toString('base64url');
    const input = `${header}.${payload}`;
    return `${input}.${sign('RSA-SHA256', Buffer.from(input), privateKey).toString('base64url')}`;
  }
  /** The NurseFlow session of a fictional account (access token kept in memory only, never logged). */
  async function session(subject = 'admin') {
    return (await createApi(baseUrl)('POST', '/api/v1/auth/kakao/session', { idToken: idToken(subject), nonce })).data;
  }
  async function login(subject = 'admin') {
    return createApi(baseUrl, (await session(subject)).accessToken);
  }
  try {
    let ready = false;
    for (let attempt = 0; attempt < 180; attempt++) {
      if (signal?.aborted) throw new DemoError('시연 시작이 취소됐습니다.');
      if (launchFailed || child.exitCode !== null || child.signalCode !== null) {
        throw new DemoError('시연 Java 서버 시작 실패. JDK 21과 최신 bootJar를 확인하세요.');
      }
      // Poll a read-only unauthenticated endpoint; login only after Spring accepts connections.
      try {
        const response = await fetch(`${baseUrl}/api/v1/wards`, { signal: AbortSignal.timeout(1_000), redirect: 'error' });
        await response.body?.cancel();
        if (response.status === 401) { ready = true; break; }
      } catch { /* Still starting. */ }
      await delay(500);
    }
    if (!ready) throw new DemoError('시연 서버 시작 대기 시간이 초과됐습니다.');
    // Prove this server trusts our ephemeral key before any seed writes.
    await login();
    if (signal?.aborted) throw new DemoError('시연 시작이 취소됐습니다.');
    return { baseUrl, issuer, login, session, stop };
  } catch (error) { await stop(); throw error; }
}
