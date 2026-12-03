// Records the web app's API responses from a fresh demo runtime into web/src/demo/demo-data.json, so the
// login screen's "시연 계정으로 바로 둘러보기" works with `npm run dev` alone (no Java, no seed, no env vars).
//
//   cd backend && ./gradlew bootJar && cd ..
//   node scripts/demo/record-web-demo.mjs --jar backend/build/libs/nurseflow-backend-0.1.0-SNAPSHOT.jar
//
// Needs Playwright with Chromium (a global install is fine). Everything recorded is fictional demo data.
import { spawn, execFile } from 'node:child_process';
import { createRequire } from 'node:module';
import { writeFile, mkdir } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { parseArgs, promisify } from 'node:util';
import { setTimeout as delay } from 'node:timers/promises';
import { startRuntime, webOrigin } from './runtime.mjs';
import { seed } from './seed.mjs';
import { publishDemoRoster, currentMonth } from './roster.mjs';
import { assignRotation } from './rotation.mjs';
import { requireDemo } from './api.mjs';
import { demoMonth } from './data.mjs';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const require = createRequire(import.meta.url);
async function loadPlaywright() {
  try { return await import('playwright'); } catch { /* fall back to a global install */ }
  // Windows cannot spawn npm.cmd directly. Only this fixed command goes through cmd.exe.
  const { stdout } = await promisify(execFile)(
    process.platform === 'win32' ? (process.env.ComSpec || 'cmd.exe') : 'npm',
    process.platform === 'win32' ? ['/d', '/s', '/c', 'npm root -g'] : ['root', '-g'],
    { windowsHide: true, timeout: 10_000 },
  );
  const globalRoot = stdout.trim();
  return require(path.join(globalRoot, 'playwright'));
}

const { values } = parseArgs({ options: { jar: { type: 'string' }, port: { type: 'string', default: '18098' } } });
if (!values.jar) throw new Error('--jar에 backend bootJar 경로를 지정하세요.');

const runtime = await startRuntime({ jar: values.jar, port: Number(values.port) });
let vite;
try {
  const admin = await runtime.login();
  const result = await seed(admin, subject => runtime.login(subject));
  const thisMonth = currentMonth();
  const nextMonth = demoMonth();
  await publishDemoRoster(admin, result.wardId, thisMonth);
  // Next month starts as an empty draft (demand and rest days only), so the demo can show 자동배치 → 공개.
  const draft = await publishDemoRoster(admin, result.wardId, nextMonth, { publish: false, generate: false });
  const draftId = draft.rosterId ?? (await admin('GET', `/api/v1/wards/${result.wardId}/rosters?month=${nextMonth}`)).data.items[0].rosterId;

  const viteCli = path.join(path.dirname(require.resolve('vite/package.json', { paths: [path.join(root, 'web')] })), 'bin/vite.js');
  vite = spawn(process.execPath, [viteCli, '--port', '5173', '--strictPort'], {
    cwd: path.join(root, 'web'), env: { ...process.env, VITE_DEV_API_TARGET: runtime.baseUrl }, stdio: 'ignore', windowsHide: true,
  });
  let viteError;
  vite.on('error', error => { viteError = error; });
  let ready = false;
  for (let i = 0; i < 60; i++) {
    await delay(500);
    if (viteError) throw viteError;
    requireDemo(vite.exitCode === null, '녹화용 웹 서버가 시작하지 못했습니다. 5173 포트와 웹 의존성을 확인하세요.');
    try { if ((await fetch(webOrigin)).ok) { ready = true; break; } } catch { /* still starting */ }
  }
  requireDemo(ready, '녹화용 웹 서버 시작 시간이 초과되었습니다.');

  const { chromium } = await loadPlaywright();
  const browser = await chromium.launch();
  const months = [currentMonth(new Date(Date.now() - 31 * 86_400_000)), thisMonth, nextMonth];
  // Stage 0: next month is an empty draft. 1: after 자동배치. 2: after 공개. The demo replays them in order.
  let stage = 0;
  const roles = {};
  const open = async (role, subject, label) => {
    const record = roles[role] ??= { session: null, stages: [{}, {}, {}], transitions: {} };
    const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
    const page = await context.newPage();
    page.on('response', async response => {
      const url = new URL(response.url());
      if (!url.pathname.startsWith('/api/v1/')) return;
      const method = response.request().method();
      const key = url.pathname.slice('/api/v1'.length) + url.search;
      if (method === 'POST' && /\/generation-jobs$/.test(url.pathname)) stage = Math.max(stage, 1);
      if (method === 'POST' && /\/confirm$/.test(url.pathname) && response.ok()) stage = 2;
      const at = stage;
      let body = '';
      try { body = await response.text(); } catch { return; }
      if (key === '/auth/web/kakao/code' || key === '/auth/web/session/refresh') {
        if (response.ok() && !record.session) record.session = { user: JSON.parse(body).user };
        return;
      }
      if (key.startsWith('/auth/')) return;
      const entry = { status: response.status(), etag: response.headers().etag ?? null, body: body === '' ? null : JSON.parse(body) };
      if (method === 'GET') record.stages[at][key] = entry;
      else record.transitions[`${method} ${key}`] = { ...entry, to: at };
    });
    await page.goto(`${webOrigin}/login`);
    await page.getByRole('button', { name: /카카오로 시작하기/ }).click();
    await page.getByRole('link', { name: new RegExp(label) }).click();
    await page.waitForURL(/\/wards\/[^/]+/, { timeout: 30_000 });
    await delay(1500);
    const base = page.url().replace(/(\/wards\/[^/?#]+).*/, '$1');
    const visit = async (p, after) => {
      await page.goto(base + p);
      await delay(1500);
      if (after) { try { await after(); await delay(1200); } catch { /* optional control */ } }
    };
    const click = (name, timeout = 2000) => page.getByRole('button', { name }).first().click({ timeout });
    return { page, context, visit, click };
  };

  const browseAdmin = async ({ page, visit, click }, ms) => {
    await visit('');
    await visit('/more');
    for (const m of ms) {
      await visit(`/published-roster?month=${m}`, async () => { await click('병동 전체'); await click(/버전 기록/); });
      await visit(`/off-requests?month=${m}`);
      await visit(`/draft-roster?month=${m}`, () => click('팀별 필요 인원'));
      for (const panel of ['staff', 'schedule-settings', 'rules', 'holiday-settings', 'off-requests', 'night-settings']) {
        await visit(`/draft-roster?${new URLSearchParams({ month: m, panel })}`);
      }
      await visit(`/roster-check?month=${m}&tab=rest`);
      await visit(`/roster-check?month=${m}&tab=hours`);
    }
    return page;
  };
  const browseNurse = async ({ visit, click }, ms) => {
    await visit('');
    await visit('/more');
    for (const m of ms) {
      await visit(`/published-roster?month=${m}`, async () => { await click('병동 전체'); await click(/버전 기록/); });
      await visit(`/published-roster?month=${m}`, () => click('내 근무'));
      await visit(`/off-requests?month=${m}`);
    }
    await visit('/off-requests?view=history');
  };

  // Stage 0 for both roles.
  const admin0 = await open('admin', 'admin', '가상 병동 관리자');
  await browseAdmin(admin0, months);
  await page0Extras(admin0);
  const nurse0 = await open('nurse', 'nurse-a2', '가상 간호사 A2');
  await browseNurse(nurse0, months);
  await nurse0.context.close();

  // Stage 1: 자동배치 on screen. The demo ward then gets the fixed rotation (server-checked, see rotation.mjs).
  await admin0.visit(`/draft-roster?month=${nextMonth}`);
  await admin0.click('자동배치 시작', 10_000);
  await admin0.page.getByRole('group', { name: '자동배치 시작 확인' }).getByRole('button', { name: '시작', exact: true }).click();
  await admin0.page.getByRole('button', { name: '다시 자동배치' }).waitFor({ timeout: 180_000 });
  requireDemo(stage === 1, '자동배치 요청을 기록하지 못했습니다.');
  const placement = await assignRotation(admin, draftId);
  console.log(`자동배치 결과: ${JSON.stringify(placement.staffing)} (서버가 거절한 배치 ${placement.refused.length}건)`);
  await browseAdmin(admin0, [nextMonth]);
  await admin0.visit('');

  // Stage 2: 공개 전 확인 → acknowledge → 공개.
  await admin0.visit(`/draft-roster?month=${nextMonth}`);
  await admin0.click('공개 전 확인', 10_000);
  const dialog = admin0.page.getByRole('dialog');
  await dialog.waitFor();
  await delay(1500);
  for (const toggle of await dialog.getByRole('checkbox', { name: /모두 확인/ }).all()) await toggle.check();
  await dialog.getByRole('button', { name: /근무표 공개하기/ }).click();
  for (let i = 0; i < 40 && stage < 2; i++) await delay(250);
  requireDemo(stage === 2, '공개 요청을 기록하지 못했습니다.');
  await delay(2000);
  await browseAdmin(admin0, [nextMonth]);
  await admin0.visit('');
  await admin0.context.close();
  const nurse2 = await open('nurse', 'nurse-a2', '가상 간호사 A2');
  await browseNurse(nurse2, [nextMonth]);
  await nurse2.context.close();

  async function page0Extras({ page, visit }) {
    for (const p of ['/staff', '/staff?view=roles', '/invitations', '/settings', '/schedule-settings', '/holiday-settings', '/night-settings']) await visit(p);
    await page.goto(`${webOrigin}/wards`); await delay(1200);
    await visit('/staff');
    const count = Math.min(await page.locator('button.staff-row').count(), 24);
    for (let i = 0; i < count; i++) {
      await visit('/staff');
      await page.locator('button.staff-row').nth(i).click(); await delay(900);
    }
  }

  for (const [role, record] of Object.entries(roles)) {
    if (!record.session) throw new Error(`${role} 세션 응답을 기록하지 못했습니다.`);
    console.log(`${role}: 단계별 GET ${record.stages.map(s => Object.keys(s).length).join('/')}개, 쓰기 ${Object.keys(record.transitions).length}개`);
  }
  await browser.close();
  const out = path.join(root, 'web/src/demo/demo-data.json');
  await mkdir(path.dirname(out), { recursive: true });
  await writeFile(out, JSON.stringify({ recordedAt: new Date().toISOString(), months: { thisMonth, nextMonth }, roles }) + '\n');
  console.log(`기록 완료: ${path.relative(root, out)}`);
} finally {
  vite?.kill();
  await runtime.stop();
}
