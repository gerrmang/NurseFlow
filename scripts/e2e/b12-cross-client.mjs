// Fictional identities, ephemeral OIDC and memory DB only. No production endpoint option.
import assert from 'node:assert/strict';
import http from 'node:http';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { randomUUID } from 'node:crypto';
import { mkdir, writeFile } from 'node:fs/promises';
import { parseArgs } from 'node:util';
import { setTimeout as delay } from 'node:timers/promises';
import { startRuntime } from '../demo/runtime.mjs';
import { verifyWebBrowser } from './b12-web-browser.mjs';
import { processScope, onTermination } from './process-scope.mjs';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const { values } = parseArgs({ options: {
  jar: { type: 'string' }, 'api-only': { type: 'boolean', default: false },
  serial: { type: 'string' }, adb: { type: 'string' },
} });
if (!values.jar) throw new Error('--jar에 이 checkout의 bootJar를 지정하세요.');
if (!values['api-only'] && (!values.serial || !values.adb)) throw new Error('--serial 및 --adb로 테스트 기기를 명시하세요. API 검사만 하려면 --api-only.');
const proof = path.join(root, 'docs/verification/b12');
const scope = processScope();
let runtime, starting;
let control;
const reversed = new Set();
const ending = onTermination(async () => {
  await scope.stop();
  // Cleanup adb commands must remain usable after the work scope is aborted.
  const { execFile } = await import('node:child_process');
  const { promisify } = await import('node:util');
  for (const port of reversed) await promisify(execFile)(values.adb, ['-s', values.serial, 'reverse', '--remove', `tcp:${port}`], { windowsHide: true, timeout: 5000 }).catch(() => {});
  if (control) { control.closeAllConnections(); await new Promise(resolve => control.close(resolve)); }
  if (starting) await starting.catch(() => {});
  await runtime?.stop();
});
const results = [];
let stage = '관리자·초대 가입·설정';
async function run(command, args, cwd = root, env = {}) {
  await new Promise((resolve, reject) => {
    const child = scope.spawn(command, args, { cwd, env: { ...process.env, ...env }, windowsHide: true, stdio: 'inherit' });
    child.once('error', () => reject(new Error('검사 프로세스를 시작하지 못했습니다.')));
    child.once('exit', code => code === 0 ? resolve() : reject(new Error(`검사 프로세스 종료 코드 ${code}`)));
  });
}
try {
  starting = startRuntime({ jar: values.jar, port: 18120, signal: scope.signal });
  runtime = await starting;
  const admin = await runtime.login('b12-admin');
  const nurse = await runtime.login('nurse-a2');
  const other = await runtime.login('nurse-b2');
  const outsider = await runtime.login('b12-outsider');
  const get = p => { scope.signal.throwIfAborted(); return admin('GET', `/api/v1${p}`); };
  const write = (method, p, body, etag) => { scope.signal.throwIfAborted(); return admin(method, `/api/v1${p}`, body, {
    'Idempotency-Key': randomUUID(), ...(etag ? { 'If-Match': etag } : {}),
  }); };
  const hospital = (await get('/hospitals/search?query=B6')).data.items[0];
  assert.ok(hospital);
  const ward = (await write('POST', '/wards', { hospital: { source: hospital.source, externalId: hospital.externalId },
    wardName: 'B12 가상 검증 병동', timeZone: 'Asia/Seoul' })).data;
  const w = `/wards/${ward.wardId}`;
  const team = (await write('POST', `${w}/teams`, { name: '가상 A팀', sortOrder: 1 })).data;
  for (const member of [nurse, other]) {
    const invitation = (await write('POST', `${w}/invitations`, { role: 'WARD_MEMBER' })).data;
    await member('POST', '/api/v1/invitations/redeem', { token: invitation.token, hospitalJoinedOn: '2021-03' });
  }
  const staff = (await get(`${w}/staff`)).data.items;
  assert.equal(staff.length, 2);
  for (const person of staff) {
    await write('PUT', `${w}/staff/${person.nurseId}/team`, { teamId: team.teamId });
    await write('PUT', `${w}/staff/${person.nurseId}/profile`, { careerStartedOn: '2018-01', rank: '팀장' });
    await write('POST', `${w}/staff/${person.nurseId}/profile/confirm`);
    await write('PUT', `${w}/staff/${person.nurseId}/roster-settings`, { seniorEligible: true, stageOverride: 3 });
  }
  const shift = (await get(`${w}/shift-types`)).data.items.find(s => s.code === 'D');
  assert.ok(shift);
  const cases = [];
  for (const [name, month, required, unfilled] of [['complete', '2027-01', 2, 0], ['shortage', '2027-02', 3, 1]]) {
    stage = `${name}: 초안·자동배치`;
    const draft = await write('POST', `${w}/rosters`, { month });
    const r = `/rosters/${draft.data.rosterId}`;
    await write('PUT', `${r}/requirements`, { items: [{ date: `${month}-09`, teamId: team.teamId,
      shiftTypeId: shift.shiftTypeId, requiredCount: required, requiredQualifications: [] }] }, draft.etag);
    let view = await get(r);
    const precheck = (await get(`${r}/generation-precheck`)).data;
    assert.ok(precheck);
    let job = (await write('POST', `${r}/generation-jobs`, { preserveLockedAssignments: true, timeLimitSeconds: 30 }, view.etag)).data;
    const deadline = Date.now() + 45_000;
    while (['QUEUED', 'RUNNING'].includes(job.status) && Date.now() < deadline) {
      await delay(100); job = (await get(`/generation-jobs/${job.jobId}`)).data;
    }
    assert.ok(['COMPLETED', 'PARTIAL'].includes(job.status), `generation ${job.status}`);
    view = await get(r);
    assert.equal(view.data.staffing.assigned, 2);
    assert.equal(view.data.staffing.unfilled, unfilled);
    stage = `${name}: 검토·명시 확인·확정`;
    const check = (await get(`${r}/confirmation-check`)).data;
    assert.equal(check.confirmable, true);
    assert.deepEqual(check.blockingViolations, []);
    assert.equal(check.generalUnfilled.count + check.seniorUnfilled.count, unfilled);
    await assert.rejects(write('POST', `${r}/confirm`, {}, view.etag), /HTTP 422/);
    await assert.rejects(nurse('GET', `/api/v1${r}`), /HTTP 403/);
    const acknowledgements = {
      generalUnfilledSlotIds: check.generalUnfilled.items.map(s => s.slotId),
      seniorUnfilledSlotIds: check.seniorUnfilled.items.map(s => s.slotId),
      hourShortfalls: check.hourShortfalls.items.map(n => ({ nurseId: n.nurseId, shortfallMinutes: n.shortfallMinutes })),
    };
    const key = randomUUID();
    const publish = () => admin('POST', `/api/v1${r}/confirm`, { acknowledgements }, { 'If-Match': view.etag, 'Idempotency-Key': key });
    const confirmed = await publish();
    assert.deepEqual((await publish()).data, confirmed.data);
    assert.ok((await get(`${r}/confirmation`)).data);
    const published = (await nurse('GET', `/api/v1${w}/published-rosters?month=${month}`)).data;
    const personal = (await nurse('GET', `/api/v1${w}/published-rosters/mine?month=${month}`)).data;
    assert.equal(published.revision, personal.revision);
    assert.equal(published.staffing.unfilled, unfilled);
    assert.equal(personal.assignments.length, 1);
    assert.ok(!('absences' in personal));
    await assert.rejects(outsider('GET', `/api/v1${w}/published-rosters?month=${month}`), /HTTP 404/);
    cases.push({ name, month, revision: personal.revision, required, unfilled, personal });
    results.push({ scenario: name, month, revision: personal.revision, required, assigned: 2, unfilled,
      generation: job.status, missingAcknowledgementRejected: true, idempotentPublication: true, permissionIsolation: true });
    console.log(`B12 ${name}: 자동배치·확인·공개 통과 (${month}, 미충원 ${unfilled})`);
  }
  if (!values['api-only']) {
    // Fresh session: client refresh does not rotate a token in use by the API setup above.
    const webSession = await runtime.session('nurse-a2');
    const screenshots = new Set();
    control = http.createServer(async (req, res) => {
      res.setHeader('Cache-Control', 'no-store');
      const capture = req.url?.match(/^\/proof\/(complete|shortage)$/);
      if (req.method === 'POST' && capture) {
        try {
          const chunks = []; let size = 0;
          for await (const chunk of req) {
            size += chunk.length;
            if (size > 10 * 1024 * 1024) { res.writeHead(413); res.end(); return; }
            chunks.push(chunk);
          }
          const png = Buffer.concat(chunks);
          assert.ok(png.subarray(0, 8).equals(Buffer.from([137, 80, 78, 71, 13, 10, 26, 10])));
          await mkdir(proof, { recursive: true });
          await writeFile(path.join(proof, `android-${capture[1]}.png`), png);
          screenshots.add(capture[1]);
          res.writeHead(204); res.end();
        } catch { res.writeHead(400); res.end(); }
        return;
      }
      if (req.method !== 'GET' || req.url !== '/fixture') { res.writeHead(404); res.end(); return; }
      let androidSession;
      try { androidSession = await runtime.session('nurse-a2'); }
      catch { res.writeHead(503); res.end(); return; }
      res.setHeader('Content-Type', 'application/json');
      res.end(JSON.stringify({ baseUrl: runtime.baseUrl, wardId: ward.wardId, wardName: ward.wardName,
        cases, androidSession, webSession }));
    });
    await new Promise((resolve, reject) => { control.once('error', reject); control.listen(18121, '127.0.0.1', resolve); });
    stage = '웹 실제 클라이언트';
    await run(process.execPath, ['node_modules/vitest/vitest.mjs', 'run', 'src/roster/B12CrossClient.server.test.tsx'], path.join(root, 'web'), { NURSEFLOW_B12_E2E: '1' });
    stage = '웹 Chromium 실제 화면';
    await mkdir(proof, { recursive: true });
    await verifyWebBrowser({ root, baseUrl: runtime.baseUrl, wardId: ward.wardId, cases, proof, scope });
    stage = 'Android 실제 화면';
    for (const port of [18120, 18121]) {
      await run(values.adb, ['-s', values.serial, 'reverse', '--no-rebind', `tcp:${port}`, `tcp:${port}`]);
      reversed.add(port);
    }
    await run(process.platform === 'win32' ? 'cmd.exe' : './gradlew', process.platform === 'win32'
      ? ['/d', '/c', 'gradlew.bat', ':app:connectedDebugAndroidTest', '-Pandroid.testInstrumentationRunnerArguments.class=com.nurseflow.app.feature.roster.B12CrossClientDeviceTest', '-Pandroid.testInstrumentationRunnerArguments.b12E2e=true', '--offline', '--no-daemon']
      : [':app:connectedDebugAndroidTest', '-Pandroid.testInstrumentationRunnerArguments.class=com.nurseflow.app.feature.roster.B12CrossClientDeviceTest', '-Pandroid.testInstrumentationRunnerArguments.b12E2e=true', '--offline', '--no-daemon'], path.join(root, 'android'), { ANDROID_SERIAL: values.serial });
    await mkdir(proof, { recursive: true });
    assert.deepEqual([...screenshots].sort(), ['complete', 'shortage'], '두 Android 캡처가 현재 실행에서 수집돼야 합니다.');
  }
  await mkdir(proof, { recursive: true });
  // Deliberate allowlist: credentials and raw API bodies never become artifacts.
  await writeFile(path.join(proof, 'result.json'), JSON.stringify({ recordedAt: new Date().toISOString(),
    scope: values['api-only'] ? 'api-only' : 'web-client-and-android-device', scenarios: results }, null, 2) + '\n');
  console.log(`B12 통과: ${values['api-only'] ? 'API만 (교차 클라이언트 완료 아님)' : '웹 클라이언트·Android 실제 화면·공개 revision 일치'}`);
} catch (error) {
  console.error(`B12 실패 단계: ${stage}`);
  throw error;
} finally {
  await ending.close(); ending.dispose();
}
