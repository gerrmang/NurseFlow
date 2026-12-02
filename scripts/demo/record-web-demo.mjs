// Records the web app's API responses from a fresh demo runtime into web/src/demo/demo-data.json, so the
// login screen's "시연 계정으로 바로 둘러보기" works with `npm run dev` alone (no Java, no seed, no env vars).
//
//   cd backend && ./gradlew bootJar && cd ..
//   node scripts/demo/record-web-demo.mjs --jar backend/build/libs/nurseflow-backend-0.1.0-SNAPSHOT.jar
//
// Needs Playwright with Chromium (a global install is fine). Everything recorded is fictional demo data.
import { spawn } from 'node:child_process';
import { createRequire } from 'node:module';
import { writeFile, mkdir } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { parseArgs } from 'node:util';
import { setTimeout as delay } from 'node:timers/promises';
import { startRuntime, webOrigin } from './runtime.mjs';
import { seed } from './seed.mjs';
import { publishDemoRoster, currentMonth } from './roster.mjs';
import { demoMonth } from './data.mjs';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const require = createRequire(import.meta.url);
async function loadPlaywright() {
  try { return await import('playwright'); } catch { /* fall back to a global install */ }
  const globalRoot = await new Promise(resolve => {
    const npm = spawn(process.platform === 'win32' ? 'npm.cmd' : 'npm', ['root', '-g']);
    let out = ''; npm.stdout.on('data', d => { out += d; }); npm.on('close', () => resolve(out.trim()));
  });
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
  // Next month stays a draft with an auto-assign result, so the admin can show the review step.
  await publishDemoRoster(admin, result.wardId, nextMonth, { publish: false });

  vite = spawn('npx', ['vite', '--port', '5173', '--strictPort'], {
    cwd: path.join(root, 'web'), env: { ...process.env, VITE_DEV_API_TARGET: runtime.baseUrl }, stdio: 'ignore',
  });
  for (let i = 0; i < 60; i++) { try { await fetch(webOrigin); break; } catch { await delay(500); } }

  const { chromium } = await loadPlaywright();
  const browser = await chromium.launch();
  const roles = {};
  const months = [currentMonth(new Date(Date.now() - 31 * 86_400_000)), thisMonth, nextMonth];
  for (const [role, subject, label] of [['admin', 'admin', '가상 병동 관리자'], ['nurse', 'nurse-a2', '가상 간호사 A2']]) {
    const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
    const page = await context.newPage();
    const responses = {};
    let session = null;
    page.on('response', async response => {
      const url = new URL(response.url());
      if (!url.pathname.startsWith('/api/v1/')) return;
      const method = response.request().method();
      const key = url.pathname.slice('/api/v1'.length) + url.search;
      let body = '';
      try { body = await response.text(); } catch { return; }
      if (key === '/auth/web/kakao/code' || key === '/auth/web/session/refresh') {
        if (response.ok()) session = JSON.parse(body);
        return;
      }
      if (method !== 'GET' || key.startsWith('/auth/')) return;
      responses[key] = { status: response.status(), etag: response.headers().etag ?? null, body: body === '' ? null : JSON.parse(body) };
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
    const click = name => page.getByRole('button', { name }).first().click({ timeout: 2000 });
    await visit('');
    await visit('/more');
    await page.goto(`${webOrigin}/wards`); await delay(1200);
    for (const m of months) {
      await visit(`/published-roster?month=${m}`, async () => { await click('병동 전체'); await click(/버전 기록/); });
      await visit(`/off-requests?month=${m}`);
    }
    if (role === 'nurse') {
      await visit('/off-requests?view=history');
      await visit('/published-roster', () => click('내 근무'));
    } else {
      for (const m of months) {
        await visit(`/draft-roster?month=${m}`, () => click('팀별 필요 인원'));
        for (const panel of ['staff', 'schedule-settings', 'rules', 'holiday-settings', 'off-requests', 'night-settings']) {
          await visit(`/draft-roster?${new URLSearchParams({ month: m, panel })}`);
        }
        await visit(`/roster-check?month=${m}&tab=rest`);
        await visit(`/roster-check?month=${m}&tab=hours`);
      }
      for (const p of ['/staff', '/staff?view=roles', '/invitations', '/settings', '/schedule-settings', '/holiday-settings', '/night-settings']) await visit(p);
      await visit('/staff');
      const rows = page.locator('button.staff-row');
      const count = Math.min(await rows.count(), 24);
      for (let i = 0; i < count; i++) {
        await visit('/staff');
        await page.locator('button.staff-row').nth(i).click(); await delay(900);
      }
    }
    if (!session) throw new Error(`${role} 세션 응답을 기록하지 못했습니다.`);
    roles[role] = { session: { user: session.user }, responses };
    console.log(`${role}: ${Object.keys(responses).length}개 응답 기록`);
    await context.close();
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
