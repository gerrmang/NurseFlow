// Records the API responses the Android app reads into android/app/src/main/assets/demo/demo-data.json, so the
// app's "시연 계정으로 둘러보기" works on an emulator without a server, Kakao keys or network.
//
//   cd backend && ./gradlew bootJar && cd ..
//   node scripts/demo/record-android-demo.mjs --jar backend/build/libs/nurseflow-backend-0.1.0-SNAPSHOT.jar
//
// Same fictional ward as the web demo (scripts/demo seed): this month published, next month an empty draft with
// team demand and rest days, preferred days off for next month. Only GET responses are stored, with their status
// and ETag; no tokens, no request headers. Writes in the app are answered by its in-memory demo ward.
import { writeFile, mkdir } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { parseArgs } from 'node:util';
import { startRuntime } from './runtime.mjs';
import { seed } from './seed.mjs';
import { publishDemoRoster, currentMonth } from './roster.mjs';
import { demoMonth, nurseAccounts } from './data.mjs';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const { values } = parseArgs({ options: { jar: { type: 'string' }, port: { type: 'string', default: '18099' } } });
if (!values.jar) throw new Error('--jar에 backend bootJar 경로를 지정하세요.');

const runtime = await startRuntime({ jar: values.jar, port: Number(values.port) });
try {
  const admin = await runtime.login();
  const result = await seed(admin, subject => runtime.login(subject));
  const thisMonth = currentMonth();
  const nextMonth = demoMonth();
  await publishDemoRoster(admin, result.wardId, thisMonth);
  await publishDemoRoster(admin, result.wardId, nextMonth, { publish: false, generate: false });

  const W = `/wards/${result.wardId}`;
  const roles = {};
  for (const [role, subject] of [['admin', 'admin'], ['nurse', nurseAccounts[0].subject]]) {
    const session = await runtime.session(subject);
    const responses = {};
    const get = async p => {
      if (p in responses) return responses[p];
      const response = await fetch(`${runtime.baseUrl}/api/v1${p}`, { headers: { authorization: `Bearer ${session.accessToken}` }, redirect: 'error' });
      const text = await response.text();
      const entry = { status: response.status, etag: response.headers.get('etag'), body: text ? JSON.parse(text) : null };
      responses[p] = entry;
      return entry;
    };
    await get('/me');
    await get('/wards');
    const wardPaths = [
      'teams', 'staff', 'staff?includeInactive=true', 'members', 'career-policy', 'invitations', 'roster-eligibility',
      'shift-types', 'shift-types?includeInactive=true', 'target-hour-policy', 'setup-readiness', 'night-policy',
      'night-dedicated-terms?includeCancelled=false', 'night-dedicated-terms?includeCancelled=true', 'support-allowances',
      'consecutive-work-policy', 'demand-template', 'my-profile', 'off-requests/policy',
    ];
    for (const p of wardPaths) await get(`${W}/${p}`);
    for (const month of [thisMonth, nextMonth]) {
      for (const p of ['published-rosters', 'published-rosters/mine', 'published-rosters/mine/changes', 'published-rosters/changes',
        'published-rosters/history', 'rosters', 'off-requests', 'holiday-calendar']) await get(`${W}/${p}?month=${month}`);
      const rosters = responses[`${W}/rosters?month=${month}`];
      for (const roster of rosters.status === 200 ? rosters.body.items : []) {
        const R = `/rosters/${roster.rosterId}`;
        for (const p of ['', '/absences', '/generation-precheck', '/confirmation-check', '/changes', '/rest-days', '/hour-diagnostics',
          '/night-diagnostics', '/demand-plan']) await get(`${R}${p}`);
      }
    }
    const staff = responses[`${W}/staff?includeInactive=true`];
    for (const nurse of staff.status === 200 ? staff.body.items : []) {
      await get(`${W}/staff/${nurse.nurseId}/work-pattern`);
      await get(`${W}/staff/${nurse.nurseId}/adjustments`);
    }
    roles[role] = { session: { user: session.user }, responses };
  }
  const out = path.join(root, 'android/app/src/main/assets/demo/demo-data.json');
  await mkdir(path.dirname(out), { recursive: true });
  await writeFile(out, JSON.stringify({ recordedAt: new Date().toISOString(), months: { thisMonth, nextMonth }, roles }));
  const counts = Object.entries(roles).map(([role, r]) => `${role} ${Object.keys(r.responses).length}`).join(', ');
  console.log(`[가상 데이터] Android 시연 응답 기록 완료 (${counts}) → ${path.relative(root, out)}`);
} finally {
  await runtime.stop();
}
