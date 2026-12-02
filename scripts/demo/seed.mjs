import { createHash } from 'node:crypto';
import { requireDemo } from './api.mjs';
import {
  hospitalId, hospitalName, wardName, teams, nurses, shifts, nurseAccounts, demoMonth, offRequests,
} from './data.mjs';

const key = label => {
  const hex = createHash('sha256').update(`nurseflow-b6-v1:${label}`).digest('hex');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-4${hex.slice(13, 16)}-a${hex.slice(17, 20)}-${hex.slice(20, 32)}`;
};
function unique(items, predicate) {
  const found = items.filter(predicate);
  requireDemo(found.length <= 1, '동일한 시연 이름이 여러 개입니다. 중복 상태를 먼저 확인하세요.');
  return found[0];
}
const matches = (actual, expected) => Object.entries(expected).every(([k, v]) => actual[k] === v);
const linkedNames = new Set(nurseAccounts.map(a => a.nurse));

/**
 * Sequential writes only. A lost POST response is recovered by GET on the next run, never blind retry.
 * [login] signs in a fictional account by subject; nurse accounts join through the real invitation API.
 */
export async function seed(api, login, { month = demoMonth() } = {}) {
  const get = async path => (await api('GET', `/api/v1${path}`)).data;
  const write = async (method, path, body, headers) => (await api(method, `/api/v1${path}`, body, headers)).data;
  const hospitals = await get('/hospitals/search?query=B6');
  const hospital = unique(hospitals.items, h => h.externalId === hospitalId && h.name === hospitalName && h.source === 'HIRA');
  requireDemo(hospital, 'B6 가상 병원 목록이 없습니다. 전용 시연 실행 명령을 사용하세요.');
  const wards = await get('/wards');
  let ward = unique(wards.items, w => w.wardName === wardName);
  if (!ward) ward = await write('POST', '/wards', {
    hospital: { source: hospital.source, externalId: hospital.externalId }, wardName, timeZone: 'Asia/Seoul',
  }, { 'Idempotency-Key': key('ward') });
  requireDemo(ward.hospitalName === hospitalName && ward.roles.includes('WARD_ADMIN'), '시연 병동 관리자 권한·병원을 확인할 수 없습니다.');
  const root = `/wards/${ward.wardId}`;

  // The server creates D/E/N with the ward. The seed never creates or overwrites shift types, only checks them.
  const types = (await get(`${root}/shift-types?includeInactive=true`)).items;
  requireDemo(types.length === shifts.length, '서버 기본 근무 유형(D/E/N)이 없거나 시연 이외의 근무 유형이 있어 중단합니다.');
  for (const spec of shifts) {
    requireDemo(types.some(t => matches(t, spec)), '기존 근무 유형이 서버 기본값과 다릅니다. 자동으로 덮어쓰지 않습니다.');
  }

  const currentTeams = (await get(`${root}/teams`)).items;
  requireDemo(currentTeams.every(t => teams.includes(t.name)), '시연 이외의 팀이 있어 중단합니다.');
  for (const [index, name] of teams.entries()) {
    let team = unique(currentTeams, t => t.name === name);
    if (!team) {
      team = await write('POST', `${root}/teams`, { name, sortOrder: index + 1 });
      currentTeams.push(team);
    }
    requireDemo(team.sortOrder === index + 1, '기존 시연 팀 순서가 달라 중단합니다.');
  }
  const current = (await get(`${root}/staff?includeInactive=true`)).items;
  requireDemo(current.every(n => nurses.some(spec => spec.displayName === n.displayName) && n.active &&
    (!n.linkedAccount || linkedNames.has(n.displayName))),
  '시연 이외의 간호사·계정 연결·비활성 기록이 있어 중단합니다.');
  const policy = await get(`${root}/career-policy`);
  requireDemo(nurses.every(n => policy.ranks.includes(n.rank)), '시연 직급(팀장·과장·신규)이 병동 경력 정책에 없습니다.');
  for (const spec of nurses) {
    if (!unique(current, n => n.displayName === spec.displayName)) {
      current.push(await write('POST', `${root}/staff`, { displayName: spec.displayName }));
    }
  }

  // Fictional nurse accounts take over their record through a real one-time invitation, as a nurse would.
  // Joining submits the nurse's hospital join month, which the profile step below confirms.
  for (const account of nurseAccounts) {
    const nurse = current.find(n => n.displayName === account.nurse);
    if (nurse.linkedAccount) continue;
    // A created invitation whose token was lost blocks a new one for the record: revoke it first.
    const invitations = (await get(`${root}/invitations`)).items;
    for (const open of invitations.filter(i => i.nurseId === nurse.nurseId && i.status === 'PENDING')) {
      await api('DELETE', `/api/v1${root}/invitations/${open.invitationId}`);
    }
    const invite = await write('POST', `${root}/invitations`, { role: 'WARD_MEMBER', nurseId: nurse.nurseId });
    const member = await login(account.subject);
    await member('POST', '/api/v1/invitations/redeem', { token: invite.token, hospitalJoinedOn: account.hospitalJoinedOn });
  }

  const records = (await get(`${root}/staff`)).items;
  for (const spec of nurses) {
    let nurse = records.find(n => n.displayName === spec.displayName);
    const path = `${root}/staff/${nurse.nurseId}`;
    const team = currentTeams.find(t => t.name === spec.team);
    if (nurse.team?.teamId !== team.teamId) nurse = await write('PUT', `${path}/team`, { teamId: team.teamId });
    if (nurse.profile.careerStartedOn !== spec.careerStartedOn || nurse.profile.rank !== spec.rank) {
      nurse = await write('PUT', `${path}/profile`, { careerStartedOn: spec.careerStartedOn, rank: spec.rank });
    }
    if (nurse.profile.status !== 'CONFIRMED') nurse = await write('POST', `${path}/profile/confirm`);
    if (nurse.stageOverride !== spec.stage || nurse.seniorEligible !== spec.seniorEligible) {
      await write('PUT', `${path}/roster-settings`, { seniorEligible: spec.seniorEligible, stageOverride: spec.stage });
    }
  }
  let staff = (await get(`${root}/staff`)).items;
  for (const team of currentTeams) {
    const ordered = nurses.filter(n => n.team === team.name).sort((a, b) => a.teamOrder - b.teamOrder)
      .map(n => staff.find(row => row.displayName === n.displayName));
    if (ordered.some((n, i) => n.teamOrder !== i + 1)) {
      await write('PUT', `${root}/teams/${team.teamId}/order`, { nurseIds: ordered.map(n => n.nurseId) });
    }
  }
  staff = (await get(`${root}/staff`)).items;

  const eligibility = await api('GET', `/api/v1${root}/roster-eligibility`);
  if (!eligibility.data.demoMode) {
    requireDemo(eligibility.etag, '시연 모드 정책 ETag가 없습니다.');
    await write('PUT', `${root}/roster-eligibility`, { demoMode: true }, { 'If-Match': eligibility.etag });
  }

  // Preferred days off for the demo month. Only missing nurse/date pairs are added, and only requests still
  // undecided get their planned decision, so confirmations or rejections made on the screens survive a rerun.
  const existing = (await get(`${root}/off-requests?month=${month}`)).items;
  for (const spec of offRequests(month)) {
    const nurse = staff.find(n => n.displayName === spec.nurse);
    let request = existing.find(r => r.nurseId === nurse.nurseId && r.date === spec.date);
    if (!request && spec.by === 'nurse') {
      const account = nurseAccounts.find(a => a.nurse === spec.nurse);
      request = (await (await login(account.subject))('POST', `/api/v1${root}/off-requests`, { date: spec.date })).data;
    } else if (!request) {
      request = await write('POST', `${root}/off-requests`, { date: spec.date, nurseId: nurse.nurseId });
    }
    if (request.status !== 'SUBMITTED' || spec.status === 'SUBMITTED') continue;
    await write('POST', `${root}/off-requests/${request.requestId}/${spec.status === 'CONFIRMED' ? 'confirm' : 'reject'}`);
  }
  await verify(api, ward.wardId, month);
  return { wardId: ward.wardId, month, teams: teams.length, nurses: nurses.length, accounts: nurseAccounts.length,
    offRequests: offRequests(month).length, shifts: shifts.length, demoMode: true };
}

/** Read-only check of everything the seed owns. Off-request decisions are checked by [verifyOffRequestStatuses]. */
export async function verify(api, wardId, month = demoMonth()) {
  const get = async suffix => (await api('GET', `/api/v1/wards/${wardId}/${suffix}`)).data;
  const teamRows = (await get('teams')).items;
  const staff = (await get('staff?includeInactive=true')).items;
  const types = (await get('shift-types?includeInactive=true')).items;
  const eligibility = await get('roster-eligibility');
  requireDemo(teamRows.length === teams.length && staff.length === nurses.length && types.length === shifts.length,
    '시연 데이터 수량 검증 실패.');
  for (const [index, name] of teams.entries()) {
    const team = unique(teamRows, t => t.name === name);
    requireDemo(team?.sortOrder === index + 1, '팀 조회 검증 실패.');
    for (const spec of nurses.filter(n => n.team === name)) {
      const nurse = unique(staff, n => n.displayName === spec.displayName);
      const account = nurseAccounts.find(a => a.nurse === spec.displayName);
      requireDemo(nurse && nurse.active && nurse.linkedAccount === Boolean(account) && nurse.team?.teamId === team.teamId &&
        nurse.rosterStage === spec.stage && nurse.stageOverride === spec.stage && nurse.teamOrder === spec.teamOrder &&
        nurse.seniorEligible === spec.seniorEligible && nurse.profile.status === 'CONFIRMED' &&
        nurse.profile.rank === spec.rank && nurse.profile.careerStartedOn === spec.careerStartedOn &&
        nurse.profile.hospitalJoinedOn === (account?.hospitalJoinedOn ?? null),
      '간호사 경력·직급·팀·순서·선임·계정 연결 조회 검증 실패.');
    }
  }
  requireDemo(shifts.every(spec => types.some(t => matches(t, spec))), '근무 유형 시간·휴게·환산 조회 검증 실패.');
  requireDemo(eligibility.demoMode && eligibility.items.length === nurses.length &&
    eligibility.items.every(n => n.eligible && n.reason === 'ELIGIBLE' && staff.some(s => s.nurseId === n.nurseId)),
  '서버 시연 모드·편성 대상 검증 실패.');
  const requests = (await get(`off-requests?month=${month}`)).items;
  requireDemo(offRequests(month).every(spec => {
    const nurse = staff.find(n => n.displayName === spec.nurse);
    return requests.some(r => r.nurseId === nurse.nurseId && r.date === spec.date &&
      r.source === (spec.by === 'nurse' ? 'NURSE' : 'ADMIN'));
  }), '희망 오프 조회 검증 실패.');
}

/** Strict check for the automated run: every planned request holds its planned decision. */
export async function verifyOffRequestStatuses(api, wardId, month = demoMonth()) {
  const get = async suffix => (await api('GET', `/api/v1/wards/${wardId}/${suffix}`)).data;
  const staff = (await get('staff')).items;
  const requests = (await get(`off-requests?month=${month}`)).items;
  const planned = offRequests(month);
  requireDemo(requests.length === planned.length && planned.every(spec => {
    const nurse = staff.find(n => n.displayName === spec.nurse);
    return requests.some(r => r.nurseId === nurse.nurseId && r.date === spec.date && r.status === spec.status);
  }), '희망 오프 상태(신청·확정·반려) 검증 실패.');
}
