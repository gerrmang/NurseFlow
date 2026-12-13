import { randomUUID } from 'node:crypto';
import { requireDemo } from './api.mjs';

/**
 * A fixed forward rotation for the demo ward, so every fictional nurse gets a natural month:
 * D·D·E·E·OF·N·N·OF (8 days, 6 shifts, at most 4 working days in a row, never Night → Day).
 * Team members start at staggered offsets, so each team covers D 2 · E 2 · N 2 every day, and the
 * order [0, 4, 1, 5, 2, 6, 3, 7] puts a senior-eligible nurse (team order 1–4) on every shift pair.
 * The day count is absolute, so the rotation continues across months (a 31st Night flows into an OF or Night).
 */
export const PATTERN = ['D', 'D', 'E', 'E', 'OF', 'N', 'N', 'OF'];
export const DEMAND = { D: 2, E: 2, N: 2 };
const OFFSET_ORDER = [0, 4, 1, 5, 2, 6, 3, 7];

const dayNumber = date => Math.round(Date.UTC(Number(date.slice(0, 4)), Number(date.slice(5, 7)) - 1, Number(date.slice(8, 10))) / 86_400_000);

/** The rotation code (D·E·N·OF) of the team member at [teamIndex] (0-based team order) on [date]. */
export function rotationCode(teamIndex, date) {
  const offset = OFFSET_ORDER.indexOf(teamIndex % OFFSET_ORDER.length);
  return PATTERN[(((dayNumber(date) + offset) % PATTERN.length) + PATTERN.length) % PATTERN.length];
}

const teamMembers = (staff, teamId) => staff.filter(n => n.team?.teamId === teamId).sort((a, b) => a.teamOrder - b.teamOrder);

/** OF rest days of the rotation, for PUT /rosters/{id}/rest-days (the consecutive-work limit resets only on OF/SOF). */
export function rotationRestDays(staff, teams, dates) {
  const items = [];
  for (const team of teams) teamMembers(staff, team.teamId).forEach((nurse, index) => {
    for (const date of dates) if (rotationCode(index, date) === 'OF') items.push({ nurseId: nurse.nurseId, date, kind: 'OF' });
  });
  return items;
}

/**
 * Fills the draft [rosterId] slot by slot through the public assignment API, so the server checks
 * every hard rule on each placement. A placement the server refuses stays an empty slot.
 */
export async function assignRotation(api, rosterId) {
  let { data: roster, etag } = await api('GET', `/api/v1/rosters/${rosterId}`);
  const wardId = roster.wardId;
  const staff = (await api('GET', `/api/v1/wards/${wardId}/staff`)).data.items;
  const teams = (await api('GET', `/api/v1/wards/${wardId}/teams`)).data.items;
  // Start from an empty draft (e.g. after an engine run), so placement order cannot trip a rest rule.
  for (const slot of roster.slots.filter(s => s.assignment)) {
    const response = await api('DELETE', `/api/v1/rosters/${rosterId}/slots/${slot.slotId}/assignment`, undefined, { 'If-Match': etag });
    etag = response.etag ?? (await api('GET', `/api/v1/rosters/${rosterId}`)).etag;
  }
  roster = (await api('GET', `/api/v1/rosters/${rosterId}`)).data;
  let placed = 0; const refused = [];
  for (const team of teams) {
    const members = teamMembers(staff, team.teamId);
    const slotsByKey = new Map();
    for (const slot of roster.slots.filter(s => s.teamId === team.teamId)) {
      const key = `${slot.date}|${slot.shiftCode}`;
      slotsByKey.set(key, [...(slotsByKey.get(key) ?? []), slot]);
    }
    for (const [key, slots] of slotsByKey) {
      const [date, code] = key.split('|');
      const onShift = members.map((nurse, index) => ({ nurse, index })).filter(m => rotationCode(m.index, date) === code)
        .sort((a, b) => Number(b.nurse.seniorEligible) - Number(a.nurse.seniorEligible));
      const ordered = [...slots].sort((a, b) => Number(b.seniorRequired) - Number(a.seniorRequired));
      for (let i = 0; i < ordered.length && i < onShift.length; i++) {
        const slot = ordered[i]; const nurse = onShift[i].nurse;
        if (slot.assignment?.nurseId === nurse.nurseId) { placed++; continue; }
        try {
          const result = await api('PUT', `/api/v1/rosters/${rosterId}/slots/${slot.slotId}/assignment`,
            { nurseId: nurse.nurseId, locked: false }, { 'If-Match': etag, 'Idempotency-Key': randomUUID() });
          etag = result.etag; placed++;
        } catch (error) {
          refused.push(`${date} ${code} ${nurse.displayName}: ${error.message}`);
          etag = (await api('GET', `/api/v1/rosters/${rosterId}`)).etag;
        }
      }
    }
  }
  roster = (await api('GET', `/api/v1/rosters/${rosterId}`)).data;
  requireDemo(roster.staffing.hardRuleViolations === 0, `순환 배치에 필수 규칙 위반이 ${roster.staffing.hardRuleViolations}건 있습니다.`);
  return { placed, refused, staffing: roster.staffing };
}
