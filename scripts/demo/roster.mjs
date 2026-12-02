import { randomUUID } from 'node:crypto';
import { setTimeout as delay } from 'node:timers/promises';
import { requireDemo } from './api.mjs';

/** This month in the ward's time zone (the seed's off requests target the next month). */
export function currentMonth(now = new Date()) {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit' }).format(now).slice(0, 7);
}

/** Per team and day: D 2명, E 1명, N 1명. Small enough that 8 fictional nurses per team can cover it. */
const DEMAND = { D: 2, E: 1, N: 1 };

function daysOf(month) {
  const [y, m] = month.split('-').map(Number);
  const last = new Date(Date.UTC(y, m, 0)).getUTCDate();
  return Array.from({ length: last }, (_, i) => `${month}-${String(i + 1).padStart(2, '0')}`);
}

/**
 * Makes the demo ward's roster for [month] visible right away: draft → team demand → server auto-assign →
 * confirmation check → confirm (publish). Everything goes through the public API, so the server still
 * enforces every hard rule; unfilled slots are acknowledged the same way an admin does on screen.
 * Already published months are left alone, so a rerun only reads.
 */
export async function publishDemoRoster(api, wardId, month = currentMonth(), { publish = true } = {}) {
  const get = async path => api('GET', `/api/v1${path}`);
  const root = `/wards/${wardId}`;
  const existing = (await get(`${root}/rosters?month=${month}`)).data.items;
  if (existing.some(r => r.status === 'PUBLISHED')) return { month, published: true, created: false };
  if (!publish && existing.some(r => r.status === 'DRAFT')) return { month, published: false, created: false };
  let rosterId = existing.find(r => r.status === 'DRAFT')?.rosterId;
  if (!rosterId) {
    rosterId = (await api('POST', `/api/v1${root}/rosters`, { month }, { 'Idempotency-Key': randomUUID() })).data.rosterId;
  }
  const teams = (await get(`${root}/teams`)).data.items;
  const shiftTypes = (await get(`${root}/shift-types`)).data.items;
  const items = [];
  for (const date of daysOf(month)) for (const team of teams) for (const [code, count] of Object.entries(DEMAND)) {
    const shift = shiftTypes.find(s => s.code === code);
    requireDemo(shift, `근무 유형 ${code}가 없습니다.`);
    items.push({ date, shiftTypeId: shift.shiftTypeId, teamId: team.teamId, requiredCount: count, requiredQualifications: [] });
  }
  // The consecutive-work limit only resets on explicit OF/SOF, so give every nurse a staggered OF every 4th day
  // (at most 3 working days in a row, 2 of 8 team members off on any day).
  const staff = (await get(`${root}/staff`)).data.items;
  const restDays = [];
  for (const team of teams) {
    staff.filter(n => n.team?.teamId === team.teamId).forEach((nurse, index) => {
      for (const date of daysOf(month)) if ((Number(date.slice(8)) + index) % 4 === 0) restDays.push({ nurseId: nurse.nurseId, date, kind: 'OF' });
    });
  }
  let roster = await get(`/rosters/${rosterId}`);
  const rests = await api('PUT', `/api/v1/rosters/${rosterId}/rest-days`, { items: restDays }, { 'If-Match': roster.etag });
  const summary = await api('PUT', `/api/v1/rosters/${rosterId}/requirements`, { items }, { 'If-Match': rests.etag });
  let job = (await api('POST', `/api/v1/rosters/${rosterId}/generation-jobs`, { preserveLockedAssignments: false },
    { 'If-Match': summary.etag, 'Idempotency-Key': randomUUID() })).data;
  for (let i = 0; i < 240 && (job.status === 'QUEUED' || job.status === 'RUNNING'); i++) {
    await delay(500);
    job = (await get(`/generation-jobs/${job.jobId}`)).data;
  }
  requireDemo(job.status === 'COMPLETED' || job.status === 'PARTIAL', `자동 배치가 끝나지 않았습니다 (${job.status}).`);
  if (!publish) return { month, published: false, created: true };
  const check = (await get(`/rosters/${rosterId}/confirmation-check`)).data;
  requireDemo(check.confirmable, '자동 배치 결과에 필수 규칙 위반이 있어 시연 근무표를 공개하지 못했습니다.');
  roster = await get(`/rosters/${rosterId}`);
  await api('POST', `/api/v1/rosters/${rosterId}/confirm`, { acknowledgements: {
    generalUnfilledSlotIds: check.generalUnfilled.items.map(i => i.slotId),
    seniorUnfilledSlotIds: check.seniorUnfilled.items.map(i => i.slotId),
    hourShortfalls: check.hourShortfalls.items.map(i => ({ nurseId: i.nurseId, shortfallMinutes: i.shortfallMinutes })),
  } }, { 'If-Match': roster.etag, 'Idempotency-Key': randomUUID() });
  return { month, published: true, created: true, unfilled: check.generalUnfilled.count };
}
