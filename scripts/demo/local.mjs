import { parseArgs } from 'node:util';
import { createInterface } from 'node:readline';
import assert from 'node:assert/strict';
import { DemoError } from './api.mjs';
import { seed, verify, verifyOffRequestStatuses } from './seed.mjs';
import { startRuntime, webOrigin } from './runtime.mjs';
import { shifts, nurses, nurseAccounts, teams } from './data.mjs';
import { verifyAccounts } from './accounts.mjs';
import { webLogin } from './weblogin.mjs';
import { publishDemoRoster } from './roster.mjs';

let runtime;
let shuttingDown = false;
const controller = new AbortController();
async function stop() {
  if (shuttingDown) return;
  shuttingDown = true;
  await runtime?.stop();
}
for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, () => {
  controller.abort();
  if (runtime) void stop().then(() => process.exit(signal === 'SIGINT' ? 130 : 143));
});

try {
  const { values } = parseArgs({ options: {
    jar: { type: 'string' }, port: { type: 'string', default: '18096' }, verify: { type: 'boolean', default: false },
  } });
  if (!values.jar) throw new DemoError('--jar에 backend bootJar 경로를 지정하세요.');
  console.log('[가상 데이터 시연] 별도 메모리 DB·가상 OIDC 서버를 시작합니다.');
  runtime = await startRuntime({ jar: values.jar, port: Number(values.port), signal: controller.signal });
  if (shuttingDown) { await runtime.stop(); process.exit(130); }
  if (values.verify) {
    const api = await runtime.login();
    const login = subject => runtime.login(subject);
    // Lose successful ward/team/staff/invitation/off-request POST responses and resume through public GETs.
    for (const [suffix, occurrence] of [['/wards', 1], ['/teams', 1], ['/staff', 5], ['/invitations', 1], ['/off-requests', 3]]) {
      let creates = 0;
      await assert.rejects(seed(async (...args) => {
        const result = await api(...args);
        if (args[0] === 'POST' && args[1].endsWith(suffix) && ++creates === occurrence) throw new DemoError('검증용 응답 유실');
        return result;
      }, login), /검증용 응답 유실/);
    }
    const result = await seed(api, login);
    await verifyOffRequestStatuses(api, result.wardId);
    let writes = 0;
    const again = await seed(async (...args) => { if (args[0] !== 'GET') writes++; return api(...args); }, login);
    assert.equal(again.wardId, result.wardId);
    assert.equal(writes, 0, '완료 후 재실행은 쓰기·중복 생성 없이 조회만 해야 합니다.');
    const root = `/api/v1/wards/${result.wardId}`;
    // The server created D/E/N with the ward: the seed never posted a shift type.
    const created = (await api('GET', `${root}/shift-types`)).data.items;
    assert.deepEqual(created.map(s => s.code).sort(), ['D', 'E', 'N']);
    // Web login through the fictional Kakao pages: the admin and a nurse each see the demo ward with their role.
    const adminWeb = await webLogin(runtime.baseUrl, 'admin');
    assert.ok(adminWeb.wards.some(w => w.wardId === result.wardId && w.roles.includes('WARD_ADMIN')));
    const nurseWeb = await webLogin(runtime.baseUrl, nurseAccounts[0].subject);
    assert.deepEqual(nurseWeb.wards.find(w => w.wardId === result.wardId)?.roles, ['WARD_MEMBER']);
    const nurseApi = await runtime.login(nurseAccounts[0].subject);
    const own = (await nurseApi('GET', `${root}/off-requests?month=${result.month}`)).data.items;
    assert.ok(own.length >= 1 && own.every(r => r.nurseId === own[0].nurseId), '간호사는 본인 희망 오프만 봐야 합니다.');
    await assert.rejects(nurseApi('GET', `${root}/staff`), /HTTP 403/);
    const before = await api('GET', `${root}/roster-eligibility`);
    await assert.rejects(api('PUT', `${root}/roster-eligibility`, { demoMode: false }, { 'If-Match': '"policy-999999"' }), /HTTP 412/);
    await api('PUT', `${root}/roster-eligibility`, { demoMode: false }, { 'If-Match': before.etag });
    const off = await api('GET', `${root}/roster-eligibility`);
    assert.equal(off.data.demoMode, false);
    assert.equal(off.data.items.length, nurses.length);
    // Without demo mode only records linked to an account can be rostered.
    assert.equal(off.data.items.filter(n => n.eligible).length, nurseAccounts.length);
    assert.ok(off.data.items.filter(n => !n.eligible).every(n => n.reason === 'DEMO_MODE_DISABLED'));
    const member = await runtime.login('member');
    // The server intentionally hides wards from non-members with 404.
    await assert.rejects(member('GET', `${root}/staff`), /HTTP 404/);
    await seed(api, login);
    const types = await api('GET', `${root}/shift-types`);
    const day = types.data.items.find(s => s.code === 'D');
    await api('PUT', `${root}/shift-types/${day.shiftTypeId}`, { ...shifts[0], recognizedMinutes: 449 }, { 'If-Match': types.etag });
    await assert.rejects(seed(api, login), /기존 근무 유형이 서버 기본값과 다릅니다/);
    const changed = await api('GET', `${root}/shift-types`);
    assert.equal(changed.data.items.find(s => s.code === 'D').recognizedMinutes, 449);
    await api('PUT', `${root}/shift-types/${day.shiftTypeId}`, shifts[0], { 'If-Match': changed.etag });
    await verify(api, result.wardId);
    await verifyAccounts(api, member, result.wardId);
    console.log('[계정 검증 성공] 관리자·간호사 가상 계정의 초대 가입·본인 프로필·권한 분리·기본 모드 편성 확인.');
    console.log(`[검증 성공] ${teams.length}팀·간호사 ${nurses.length}명·간호사 계정 ${nurseAccounts.length}개·희망 오프 ${result.offRequests}건, ` +
      '서버 기본 D/E/N, 웹 가상 로그인(관리자·간호사), 5종 생성 응답 유실 복구·재실행 쓰기 0건·시연 모드 해제/복구·412·타 계정 404·기존 근무 설정 보존 확인.');
  } else {
    const show = async () => {
      try {
        const admin = await runtime.login();
        const result = await seed(admin, subject => runtime.login(subject));
        // Publish this month's roster too, so the nurse home and the roster screens have something to show.
        const roster = await publishDemoRoster(admin, result.wardId);
        process.exitCode = 0;
        console.log(`${roster.month} 근무표 ${roster.created ? '자동 배치·공개 완료' : '이미 공개됨'}${roster.unfilled ? ` (미충원 ${roster.unfilled}칸 확인 후 공개)` : ''}.`);
        console.log(`[시연 모드 ON / 가상 데이터] ${runtime.baseUrl} / 병동 ${result.wardId}`);
        console.log(`${result.teams}팀·간호사 ${result.nurses}명(간호사 계정 ${result.accounts}개)·D/E/N·` +
          `${result.month} 희망 오프 ${result.offRequests}건·편성 대상 ${result.nurses}명 조회 검증 성공.`);
      } catch (error) {
        process.exitCode = 1;
        console.error(error instanceof DemoError ? error.message : '가상 데이터 조회·생성 검증 실패.');
        console.error('메모리 DB는 유지됩니다. r로 상태를 다시 조회하거나 q로 종료하세요.');
      }
    };
    await show();
    console.log('r + Enter: 재실행 / Ctrl+C 또는 q + Enter: 종료·메모리 DB 폐기');
    console.log('웹 화면으로 보기: 다른 터미널에서 web 폴더로 이동해');
    console.log(`  VITE_DEV_API_TARGET=${runtime.baseUrl} npm run dev  (PowerShell: $env:VITE_DEV_API_TARGET="${runtime.baseUrl}"; npm run dev)`);
    console.log(`  ${webOrigin} 에서 로그인 → 가상 로그인 페이지에서 관리자 또는 간호사 계정을 고르세요.`);
    console.log('Android 앱과 실제 Kakao 계정은 이 가상 로그인을 쓰지 않습니다.');
    const input = createInterface({ input: process.stdin });
    // Sequential line handling prevents overlapping writes when r is pressed repeatedly.
    for await (const line of input) {
      if (line.trim() === 'q') { input.close(); break; }
      if (line.trim() === 'r') await show();
    }
  }
} catch (error) {
  console.error(error instanceof DemoError ? error.message : '시연 실행 또는 검증 실패. 사용법·JDK·빌드 상태를 확인하세요.');
  process.exitCode = 1;
} finally { await stop(); }
