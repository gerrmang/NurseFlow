// Real B11 APIs; fictional identities, disposable memory DB, no production data.
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { startRuntime } from '../demo/runtime.mjs';
import { seed } from '../demo/seed.mjs';

const jar = process.env.NURSEFLOW_B11_JAR;
if (!jar) throw new Error('NURSEFLOW_B11_JAR에 이 checkout의 bootJar 경로를 지정하세요.');
const runtime = await startRuntime({ jar, port: Number(process.env.NURSEFLOW_B11_PORT || 18112) });
let stage = '가상 데이터 준비';
try {
  const admin = await runtime.login('admin'), member = await runtime.login('member'), outsider = await runtime.login('outsider');
  const { wardId } = await seed(admin, subject => runtime.login(subject));
  const root = `/api/v1/wards/${wardId}`;
  const staff = (await admin('GET', `${root}/staff`)).data.items;
  const first = staff.find(n => n.seniorEligible);
  const second = staff.find(n => n.seniorEligible && n.nurseId !== first.nurseId && n.team?.teamId === first.team?.teamId);
  assert.ok(first && second);
  const invite = (await admin('POST', `${root}/invitations`, { role: 'WARD_MEMBER', nurseId: first.nurseId })).data;
  await member('POST', '/api/v1/invitations/redeem', { token: invite.token, hospitalJoinedOn: '2024-01' });
  const shift = (await admin('GET', `${root}/shift-types`)).data.items.find(s => s.code === 'D');
  const month = '2027-01';
  const write = (method, path, body, etag) => admin(method, path, body, { 'Idempotency-Key': randomUUID(), ...(etag ? { 'If-Match': etag } : {}) });
  async function publish(view) {
    const check = (await admin('GET', `/api/v1/rosters/${view.data.rosterId}/confirmation-check`)).data;
    return write('POST', `/api/v1/rosters/${view.data.rosterId}/confirm`, { acknowledgements: {
      generalUnfilledSlotIds: check.generalUnfilled.items.map(s => s.slotId), seniorUnfilledSlotIds: check.seniorUnfilled.items.map(s => s.slotId),
      hourShortfalls: check.hourShortfalls.items.map(n => ({ nurseId: n.nurseId, shortfallMinutes: n.shortfallMinutes })),
    } }, view.etag);
  }
  stage = '최초 공개';
  assert.equal((await member('GET', `${root}/published-rosters/history?month=${month}`)).data.items.length, 0);
  let draft = await write('POST', `${root}/rosters`, { month });
  let rosterId = draft.data.rosterId;
  await write('PUT', `/api/v1/rosters/${rosterId}/requirements`, { items: [{ date: `${month}-09`, teamId: first.team.teamId, shiftTypeId: shift.shiftTypeId, requiredCount: 1, requiredQualifications: [] }] }, draft.etag);
  draft = await admin('GET', `/api/v1/rosters/${rosterId}`);
  await write('PUT', `/api/v1/rosters/${rosterId}/slots/${draft.data.slots[0].slotId}/assignment`, { nurseId: first.nurseId, locked: false }, draft.etag);
  draft = await admin('GET', `/api/v1/rosters/${rosterId}`);
  await publish(draft);
  const initial = (await member('GET', `${root}/published-rosters/mine/changes?month=${month}`)).data;
  assert.equal(initial.previousRevision, null); assert.deepEqual(initial.changes, []);
  stage = '수정 초안 공개 전 보존';
  draft = await write('POST', `${root}/rosters`, { month });
  rosterId = draft.data.rosterId;
  draft = await admin('GET', `/api/v1/rosters/${rosterId}`);
  assert.equal(draft.data.slots[0].assignment.nurseId, first.nurseId);
  await write('PUT', `/api/v1/rosters/${rosterId}/slots/${draft.data.slots[0].slotId}/assignment`, { nurseId: second.nurseId, locked: false }, draft.etag);
  draft = await admin('GET', `/api/v1/rosters/${rosterId}`);
  assert.equal((await member('GET', `${root}/published-rosters/mine?month=${month}`)).data.revision, initial.revision);
  stage = '재공개 비교';
  await publish(draft);
  const personal = (await member('GET', `${root}/published-rosters/mine/changes?month=${month}`)).data;
  const ward = (await member('GET', `${root}/published-rosters/changes?month=${month}`)).data;
  const history = (await member('GET', `${root}/published-rosters/history?month=${month}`)).data;
  assert.equal(history.items.length, 2); assert.equal(personal.revision, history.items[0].revision); assert.equal(personal.previousRevision, initial.revision);
  assert.equal(personal.changes[0].before[0].shiftType, 'D'); assert.deepEqual(personal.changes[0].after, []);
  assert.equal(ward.changes[0].before[0].nurseId, first.nurseId); assert.equal(ward.changes[0].after[0].nurseId, second.nurseId);
  assert.equal(ward.revision, personal.revision); assert.deepEqual(ward.changedDates, [`${month}-09`]);
  assert.ok(!('absences' in personal) && !('affectedAssignments' in ward));
  stage = '계정별 권한';
  await assert.rejects(outsider('GET', `${root}/published-rosters/changes?month=${month}`), /HTTP 404/);
  await assert.rejects(admin('GET', `${root}/published-rosters/mine/changes?month=${month}`), /HTTP 403/);
  console.log('B11 실서버 검증 통과: 최초 공개·수정 초안 보존·본인/병동 재공개 비교·공개 이력·권한 격리');
} catch (error) {
  console.error(`B11 검증 실패 단계: ${stage}`);
  throw error;
} finally { await runtime.stop(); }
