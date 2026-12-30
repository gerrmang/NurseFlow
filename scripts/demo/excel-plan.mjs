import { DemoError, requireDemo } from './api.mjs';

/** Sheet codes the roster knows, as the server stores them. Everything else stops the run rather than being guessed. */
const CODES = { D: 'D', DD: 'D', E: 'E', ET: 'E', N: 'N', OF: 'OF', SOF: 'SOF', VY: 'VY' };
const WORK = new Set(['D', 'E', 'N']);
const LAST_ROW = 60;
const pad = n => String(n).padStart(2, '0');
export const daysIn = month => new Date(Date.UTC(Number(month.slice(0, 4)), Number(month.slice(5)), 0)).getUTCDate();
export const dateOf = (month, day) => `${month}-${pad(day)}`;
export const previousMonth = month => new Date(Date.UTC(Number(month.slice(0, 4)), Number(month.slice(5)) - 2, 1)).toISOString().slice(0, 7);

/** Header row ("성 명"), name column and the column of day 1. */
function layout(cell) {
  for (let row = 1; row <= 10; row++) for (let column = 1; column <= 10; column++) {
    if (cell(row, column)?.replace(/\s/g, '') !== '성명') continue;
    for (let day = column + 1; day <= column + 4; day++) if (cell(row, day) === '1') return { row, name: column, day };
  }
  throw new DemoError('시트에서 성명·날짜 머리글을 찾지 못했습니다.');
}
/** The name without the employee number in parentheses: that number is never sent anywhere. */
const plainName = value => value?.replace(/\(.*/s, '').trim() || null;

function rows(cell) {
  const at = layout(cell);
  const found = [];
  for (let row = at.row + 2; row <= LAST_ROW; row++) {
    const name = plainName(cell(row, at.name));
    if (name) found.push({ row, name, code: day => cell(row, at.day + day - 1)?.toUpperCase() ?? null });
  }
  return found;
}

/**
 * Nurses of teams A~D and the Night-dedicated group N, with what is already entered for the month. Rows above team A
 * are left out. [previous] gives the last week of the month before, so rules hold across the month boundary.
 */
export function readPeople(cell, previous, month) {
  const before = previous && new Map(rows(previous).map(r => [r.name, r]));
  const people = [];
  let team = null;
  const lastDay = daysIn(previousMonth(month));
  for (const row of rows(cell)) {
    team = cell(row.row, 1)?.match(/^([A-DN])(?:\(\d+\))?$/)?.[1] ?? team;
    if (!team) continue;
    const days = Array.from({ length: daysIn(month) }, (_, i) => {
      const code = row.code(i + 1);
      requireDemo(!code || CODES[code], `${i + 1}일에 알 수 없는 근무 코드(${code})가 있습니다.`);
      return code ? CODES[code] : null;
    });
    const last = before?.get(row.name);
    // Education and similar codes count as rest here: they are not a D/E/N shift the server could check.
    const tail = Array.from({ length: 7 }, (_, i) => (last ? CODES[last.code(lastDay - 6 + i)] ?? 'OF' : 'OF'));
    people.push({ name: row.name, team, days, tail });
  }
  requireDemo(people.length > 0, 'A~D팀 간호사를 찾지 못했습니다.');
  requireDemo(new Set(people.map(p => p.name)).size === people.length, '이름이 같은 간호사가 있어 구분할 수 없습니다.');
  return people;
}

/**
 * The server counts blank days as possible work when a shift is entered by hand, so shifts entered ahead can pass the
 * consecutive-work limit before anything is placed between them. Puts an OF on the first blank day of such a run and
 * returns what it added as [name, day].
 */
export function splitLongRuns(people, limit) {
  const added = [];
  for (const person of people) {
    const all = [...person.tail, ...person.days];
    let worked = 0;
    let blank = null;
    for (let i = 0; i < all.length; i++) {
      if (all[i] === 'OF' || all[i] === 'SOF') { worked = 0; blank = null; continue; }
      if (all[i] === null) { blank ??= i; continue; }
      if (!WORK.has(all[i]) || ++worked <= limit) continue;
      requireDemo(blank !== null, `미리 넣은 근무가 연속 ${limit}일을 넘는 간호사가 있습니다.`);
      all[blank] = person.days[blank - person.tail.length] = 'OF';
      added.push([person.name, blank - person.tail.length + 1]);
      worked = all.slice(blank, i + 1).filter(c => WORK.has(c)).length;
      blank = null;
    }
  }
  return added;
}
