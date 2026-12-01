import type { PersonalChanges, WardChanges } from '../api/revisionApi'

export interface RevisionShift { code: string; start: string; end: string }
export interface RevisionRow { key: string; date: string; name: string; before: RevisionShift[]; after: RevisionShift[] }
const signature = (items: RevisionShift[]) => JSON.stringify(items.map(item => [item.code, item.start, item.end]).sort())
/** Ward responses contain unchanged assignees too: compare each nurse's whole day, preserving multiple shifts. */
export function revisionRows(data: PersonalChanges | WardChanges): RevisionRow[] {
  if (!('changedDates' in data)) return data.changes.map(item => ({
    key: item.date, date: item.date, name: '내 근무',
    before: item.before.map(s => ({ code: s.shiftType, start: s.startsAt, end: s.endsAt })),
    after: item.after.map(s => ({ code: s.shiftType, start: s.startsAt, end: s.endsAt })),
  })).sort((a, b) => a.date.localeCompare(b.date))
  const rows = new Map<string, RevisionRow>()
  for (const change of data.changes) {
    for (const side of ['before', 'after'] as const) {
      for (const shift of change[side]) {
        const key = `${change.date}:${shift.nurseId}`
        const row = rows.get(key) ?? { key, date: change.date, name: shift.displayName ?? '이름 없음', before: [], after: [] }
        row[side].push({ code: shift.shiftCode, start: shift.startsAt, end: shift.endsAt })
        rows.set(key, row)
      }
    }
  }
  return [...rows.values()].filter(row => signature(row.before) !== signature(row.after)).sort((a, b) => a.date.localeCompare(b.date) || a.name.localeCompare(b.name, 'ko') || a.key.localeCompare(b.key))
}
