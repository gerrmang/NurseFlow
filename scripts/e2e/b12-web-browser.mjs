import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import path from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import { nurseAccounts } from '../demo/data.mjs';

const require = createRequire(import.meta.url);

/** Real Chromium + Vite + web cookie login + Spring. No recorded responses or demo-mode interception. */
export async function verifyWebBrowser({ root, baseUrl, wardId, cases, proof, scope }) {
  scope.signal.throwIfAborted();
  const origin = 'http://localhost:5173';
  // Never attach to or stop a user's existing dev server.
  try { await fetch(origin, { signal: AbortSignal.timeout(1000) }); throw new Error('B12: 5173 포트가 사용 중입니다.'); }
  catch (e) { if (e.message.startsWith('B12:')) throw e; }
  const viteCli = path.join(path.dirname(require.resolve('vite/package.json', { paths: [path.join(root, 'web')] })), 'bin/vite.js');
  const vite = scope.spawn(process.execPath, [viteCli, '--port', '5173', '--strictPort'], {
    cwd: path.join(root, 'web'), env: { ...process.env, VITE_DEV_API_TARGET: baseUrl }, windowsHide: true, stdio: 'ignore',
  });
  let launchFailed = false;
  vite.on('error', () => { launchFailed = true; });
  let browser;
  let releaseBrowser;
  try {
    let ready = false;
    for (let i = 0; i < 60; i++) {
      scope.signal.throwIfAborted();
      if (launchFailed || vite.exitCode !== null) throw new Error('B12 웹 서버 시작 실패');
      try { if ((await fetch(origin, { signal: AbortSignal.timeout(1000) })).ok) { ready = true; break; } } catch { /* Starting. */ }
      await delay(250);
    }
    assert.ok(ready, 'B12 웹 서버 준비 시간 초과');
    const { chromium } = require(require.resolve('playwright', { paths: [path.join(root, 'web')] }));
    const launching = chromium.launch();
    releaseBrowser = scope.defer(async () => { const opened = await launching; await opened.close(); });
    browser = await launching;
    scope.signal.throwIfAborted();
    const context = await browser.newContext({ viewport: { width: 1440, height: 1000 } });
    const page = await context.newPage();
    await page.goto(`${origin}/login`);
    await page.getByRole('button', { name: /카카오로 시작하기/ }).click();
    await page.getByRole('link', { name: `${nurseAccounts[0].nurse} (간호사 화면)`, exact: true }).click();
    await page.waitForURL(/\/wards\/[^/]+/, { timeout: 30_000 });
    for (const c of cases) {
      const [personalResponse] = await Promise.all([
        page.waitForResponse(r => new URL(r.url()).pathname.endsWith('/published-rosters/mine') && new URL(r.url()).searchParams.get('month') === c.month && r.ok()),
        page.goto(`${origin}/wards/${wardId}/published-roster?month=${c.month}`),
      ]);
      const personal = await personalResponse.json();
      assert.equal(personal.revision, c.revision);
      assert.deepEqual(personal.assignments, c.personal.assignments);
      await page.getByRole('button', { name: `${c.month}-09 보기`, exact: true }).click();
      await page.screenshot({ path: path.join(proof, `web-${c.name}-personal.png`), fullPage: true });
      await page.getByRole('button', { name: /버전 기록/ }).click();
      await page.getByText(`공개본 v${c.revision}`, { exact: true }).waitFor();
      await page.screenshot({ path: path.join(proof, `web-${c.name}-revision.png`), fullPage: true });
      await page.getByRole('button', { name: '근무표로 돌아가기', exact: true }).click();
      const [wardResponse] = await Promise.all([
        page.waitForResponse(r => new URL(r.url()).pathname.endsWith('/published-rosters') && new URL(r.url()).searchParams.get('month') === c.month && r.ok()),
        page.getByRole('button', { name: '병동 전체', exact: true }).click(),
      ]);
      const ward = await wardResponse.json();
      assert.equal(ward.revision, c.revision);
      assert.equal(ward.staffing.unfilled, c.unfilled);
      await page.getByRole('region', { name: '병동 전체 공개 근무표', exact: true }).waitFor();
      await page.screenshot({ path: path.join(proof, `web-${c.name}-ward.png`), fullPage: true });
    }
    await context.close();
  } finally {
    if (browser) await browser.close();
    releaseBrowser?.();
    await scope.stopChild(vite);
  }
}
