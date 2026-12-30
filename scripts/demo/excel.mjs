import { parseArgs } from 'node:util';
import { createInterface } from 'node:readline';
import { randomUUID } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { setTimeout as delay } from 'node:timers/promises';
import { DemoError, requireDemo } from './api.mjs';
import { dateOf, daysIn, previousMonth, readPeople, splitLongRuns } from './excel-plan.mjs';
import { startRuntime, webOrigin } from './runtime.mjs';
import { readWorkbook } from './xlsx.mjs';

/*
 * Puts a ward's own Excel roster into the local demo server, ready for the admin to press 자동배치 on the web screen.
 * The file is read on this computer only: names go to the in-memory database and nowhere else, employee numbers are
 * dropped, and everything is gone when the command ends.
 */
const TEAMS = ['A', 'B', 'C', 'D'];
const CREDIT = { D: 450, E: 450, N: 540 }; // The sheet's own hour formula: D·E 7.5시간, N 9시간.
const idempotent = () => ({ 'Idempotency-Key': randomUUID() });

async function setUpWard(call, people, month, { support, holidays }) {
  const hospital = (await call('GET', '/hospitals/search?query=B6')).data.items[0];
  const ward = (await call('POST', '/wards', { hospital: { source: hospital.source, externalId: hospital.externalId },
    wardName: '엑셀 시연 병동', timeZone: 'Asia/Seoul' }, idempotent())).data;
  const root = `/wards/${ward.wardId}`;
  const shifts = {};
  for (const [code, targetCreditMinutes] of Object.entries(CREDIT)) {
    const current = await call('GET', `${root}/shift-types`);
    const { shiftTypeId, displayName, kind, startTime, endTime, spansMidnight } = current.data.items.find(s => s.code === code);
    shifts[code] = shiftTypeId;
    await call('PUT', `${root}/shift-types/${shiftTypeId}`, { code, displayName, kind, startTime, endTime, spansMidnight, targetCreditMinutes }, { 'If-Match': current.etag });
  }
  // Weekday holidays lower the monthly target hours, as in the sheet's own total.
  const calendar = `${root}/holiday-calendar?month=${month}`;
  await call('PUT', calendar, { days: holidays.filter(date => date.startsWith(month)).map(date => ({ date, kind: 'PUBLIC_HOLIDAY', name: '공휴일' })) },
    { 'If-Match': (await call('GET', calendar)).etag });
  const teams = {};
  for (const [index, team] of [...TEAMS, 'N'].entries()) {
    teams[team] = (await call('POST', `${root}/teams`, { name: team === 'N' ? 'N 전담' : `${team}팀`, sortOrder: index + 1 })).data.teamId;
  }
  for (const person of people) {
    person.id = (await call('POST', `${root}/staff`, { displayName: person.name })).data.nurseId;
    const path = `${root}/staff/${person.id}`;
    await call('PUT', `${path}/team`, { teamId: teams[person.team] });
    // The sheet has no senior mark, so nobody is held back from the one slot a team has per shift.
    await call('PUT', `${path}/roster-settings`, { seniorEligible: true, stageOverride: null });
    if (person.team === 'N') await call('PUT', `${path}/work-pattern`, { workPattern: 'NIGHT_ONLY' });
  }
  for (const team of [...TEAMS, 'N']) {
    const nurseIds = people.filter(p => p.team === team).map(p => p.id);
    if (nurseIds.length) await call('PUT', `${root}/teams/${teams[team]}/order`, { nurseIds });
  }
  if (support) for (const person of people.filter(p => p.team !== 'N')) for (const team of TEAMS) {
    if (team !== person.team) await call('POST', `${root}/support-allowances`, { nurseId: person.id, teamId: teams[team],
      startDate: dateOf(month, 1), endDate: dateOf(month, daysIn(month)), shiftTypeIds: [shifts.D, shifts.E] }, idempotent());
  }
  return { wardId: ward.wardId, root, shifts, teams };
}

/** Creates the month's draft with [codeOf]'s days: shifts as locked placements, OF/SOF as rest days, VY as leave. */
async function enterMonth(call, ward, people, month, codeOf, demand) {
  const id = (await call('POST', `${ward.root}/rosters`, { month }, idempotent())).data.rosterId;
  const root = `/rosters/${id}`;
  const rest = [], leave = [], fixed = [], need = new Map();
  const add = (date, code, team, count) => {
    const key = `${date}|${code}|${team}`;
    need.set(key, { date, shiftTypeId: ward.shifts[code], teamId: ward.teams[team], requiredQualifications: [], requiredCount: count(need.get(key)?.requiredCount ?? 0) });
  };
  for (let day = 1; day <= daysIn(month); day++) {
    const date = dateOf(month, day);
    for (const person of people) {
      const code = codeOf(person, day);
      if (code === 'OF' || code === 'SOF') rest.push({ nurseId: person.id, date, kind: code });
      else if (code === 'VY') leave.push({ nurseId: person.id, date });
      else if (code) { fixed.push({ person, date, code }); add(date, code, person.team, n => n + 1); }
    }
    if (demand) for (const team of TEAMS) for (const code of ['D', 'E']) add(date, code, team, n => Math.max(1, n));
  }
  const etag = async () => (await call('GET', root)).etag;
  await call('PUT', `${root}/rest-days`, { items: rest }, { 'If-Match': await etag() });
  await call('PUT', `${root}/requirements`, { items: [...need.values()] }, { 'If-Match': await etag() });
  for (const { nurseId, date } of leave) {
    const start = Date.parse(`${date}T00:00:00+09:00`);
    await call('POST', `${root}/absences`, { nurseId, kind: 'APPROVED_LEAVE', startsAt: new Date(start).toISOString(),
      endsAt: new Date(start + 86_400_000).toISOString() }, { 'If-Match': await etag(), ...idempotent() });
  }
  const { slots } = (await call('GET', root)).data;
  for (const { person, date, code } of fixed) {
    const index = slots.findIndex(s => s.date === date && s.shiftTypeId === ward.shifts[code] && s.teamId === ward.teams[person.team]);
    const [slot] = slots.splice(index, 1);
    await call('PUT', `${root}/slots/${slot.slotId}/assignment`, { nurseId: person.id, locked: true },
      { 'If-Match': await etag(), ...idempotent() });
  }
  return { id, root, etag, fixed: fixed.length };
}

/** The last week of the month before, published, so 이브닝→데이 and consecutive days are checked across the 1st. */
async function publishLastWeek(call, ward, people, month) {
  const before = previousMonth(month);
  const first = daysIn(before) - 6;
  const draft = await enterMonth(call, ward, people, before, (p, day) => (day < first ? null : p.tail[day - first]), false);
  const check = (await call('GET', `${draft.root}/confirmation-check`)).data;
  await call('POST', `${draft.root}/confirm`, { acknowledgements: {
    generalUnfilledSlotIds: check.generalUnfilled.items.map(i => i.slotId),
    seniorUnfilledSlotIds: check.seniorUnfilled.items.map(i => i.slotId),
    hourShortfalls: check.hourShortfalls.items.map(i => ({ nurseId: i.nurseId, shortfallMinutes: i.shortfallMinutes })),
  } }, { 'If-Match': await draft.etag(), ...idempotent() });
}

async function generate(call, draft) {
  let job = (await call('POST', `${draft.root}/generation-jobs`, { preserveLockedAssignments: true },
    { 'If-Match': await draft.etag(), ...idempotent() })).data;
  while (job.status === 'QUEUED' || job.status === 'RUNNING') {
    await delay(200);
    job = (await call('GET', `/generation-jobs/${job.jobId}`)).data;
  }
  const { staffing } = (await call('GET', draft.root)).data;
  console.log(`자동배치 ${job.status}: 필요 ${staffing.required}칸 중 ${staffing.assigned}칸 배치, 빈칸 ${staffing.unfilled}, 필수 규칙 위반 ${staffing.hardRuleViolations}건`);
}

let runtime;
const controller = new AbortController();
for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, () => {
  controller.abort();
  void runtime?.stop().then(() => process.exit(130));
});
try {
  const { values } = parseArgs({ options: {
    jar: { type: 'string' }, xlsx: { type: 'string' }, port: { type: 'string', default: '18096' },
    month: { type: 'string', default: '2027-01' }, sheet: { type: 'string', default: '요걸로' },
    previous: { type: 'string', default: '12-1' }, 'own-team-only': { type: 'boolean', default: false },
    holiday: { type: 'string', multiple: true, default: ['2027-01-01'] }, generate: { type: 'boolean', default: false },
  } });
  if (!values.jar || !values.xlsx) throw new DemoError('--jar에 bootJar, --xlsx에 엑셀 파일 경로를 지정하세요.');
  if (!/^\d{4}-(0[1-9]|1[0-2])$/.test(values.month)) throw new DemoError('--month는 2027-01 형식이어야 합니다.');
  const file = await readFile(values.xlsx).catch(() => { throw new DemoError('엑셀 파일을 열지 못했습니다. 경로를 확인하세요.'); });
  const workbook = readWorkbook(file);
  const people = readPeople(workbook(values.sheet), workbook(values.previous), values.month);
  console.log(`엑셀 '${values.sheet}': ${TEAMS.concat('N').map(t => `${t} ${people.filter(p => p.team === t).length}명`).join(', ')}`);
  runtime = await startRuntime({ jar: values.jar, port: Number(values.port), signal: controller.signal });
  const api = await runtime.login();
  const call = (method, path, body, headers) => api(method, `/api/v1${path}`, body, headers);
  const ward = await setUpWard(call, people, values.month, { support: !values['own-team-only'], holidays: values.holiday });
  const policy = (await call('GET', `${ward.root}/consecutive-work-policy`)).data;
  requireDemo(Number.isInteger(policy.maxConsecutiveWorkDays), '연속 근무 한도를 읽지 못했습니다.');
  const added = splitLongRuns(people, policy.maxConsecutiveWorkDays);
  await publishLastWeek(call, ward, people, values.month);
  const draft = await enterMonth(call, ward, people, values.month, (p, day) => p.days[day - 1], true);
  console.log(`${values.month} 초안: 미리 넣은 근무 ${draft.fixed}칸 고정, D·E는 팀마다 하루 1명(합계 각 4명).`);
  for (const [name, day] of added) console.log(`  ${name} ${day}일에 OF를 넣었습니다(앞뒤 근무가 연속 ${policy.maxConsecutiveWorkDays}일을 넘지 않게).`);
  if (values.generate) await generate(call, draft);
  console.log('\n웹 화면으로 보기: 다른 터미널에서 web 폴더로 이동해');
  console.log(`  PowerShell: $env:VITE_DEV_API_TARGET="${runtime.baseUrl}"; npm run dev`);
  console.log(`  macOS/Linux: VITE_DEV_API_TARGET=${runtime.baseUrl} npm run dev`);
  console.log(`${webOrigin} → 카카오로 시작하기 → 가상 병동 관리자 → 왼쪽 메뉴 근무표 → ${values.month}${values.generate ? '' : ' → 자동 배치 → 시작'}`);
  console.log('q + Enter 또는 Ctrl+C: 종료(넣은 자료는 모두 사라집니다)');
  const input = createInterface({ input: process.stdin });
  for await (const line of input) if (line.trim() === 'q') { input.close(); break; }
} catch (error) {
  console.error(error instanceof DemoError ? error.message : '엑셀 시연 실행 실패. 사용법·JDK·빌드 상태를 확인하세요.');
  process.exitCode = 1;
} finally { await runtime?.stop(); }
