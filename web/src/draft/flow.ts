import type { ConfirmationCheck, Roster } from './draftApi'

export const STEPS = ['대상 월', '준비 확인', '자동배치', '문제 칸 수정', '확정·공개'] as const

/**
 * The 0-based index into STEPS of the step the admin is on, read from the server's state rather than kept on the client:
 * no draft or no demand yet → preparation, demand but nobody placed → auto placement,
 * anyone placed → fixing problem slots. Publishing finishes every step.
 */
export function currentStep(input: { roster: Roster | null; running: boolean; confirming: boolean; published: boolean }): number {
  if (input.published) return STEPS.length
  const roster = input.roster
  if (!roster || roster.slots.length === 0) return 1
  if (input.running || !roster.slots.some(s => s.assignment)) return 2
  return input.confirming ? 4 : 3
}

/** Where each readiness item is fixed. Keys without a web screen yet have no link. */
export const readinessLinks: Partial<Record<string, { path: string; label: string }>> = {
  SHIFT_TYPES: { path: 'schedule-settings', label: '근무 유형 설정하기' },
  STAFF: { path: 'staff', label: '구성원 관리로 가기' },
  TEAM_SENIORS: { path: 'staff', label: '선임 지정하러 가기' },
  TARGET_HOURS: { path: 'holiday-settings', label: '목표 시간 설정하기' },
  HOLIDAY_CALENDAR: { path: 'holiday-settings', label: '휴일 달력 확인하기' },
  PENDING_OFF_REQUESTS: { path: 'off-requests', label: '희망 오프 검토하기' },
  NIGHT_POLICY: { path: 'night-settings', label: 'Night 정책 설정하기' },
  NIGHT_DEDICATED: { path: 'night-settings', label: 'Night 전담 설정하기' },
}

export const readinessTitle: Partial<Record<string, string>> = {
  SHIFT_TYPES: '근무 유형', STAFF: '편성 대상 간호사', TEAM_SENIORS: '팀 선임', WORK_RULES: '근무 규칙', OFF_REQUEST_POLICY: '희망 오프 정책',
  TARGET_HOURS: '목표 시간', REQUIREMENTS: '필요 인원', HOLIDAY_CALENDAR: '휴일 달력', PENDING_OFF_REQUESTS: '검토할 희망 오프', NIGHT_POLICY: 'Night 정책', NIGHT_DEDICATED: 'Night 전담',
}

export interface Problem { slotId: string; date: string; shiftCode: string; teamId: string | null; kind: 'senior' | 'general'; message: string }

/** Slots the admin should look at before publishing, senior gaps first, each date in order. */
export function problemSlots(check: ConfirmationCheck | null): Problem[] {
  if (!check) return []
  const senior = check.seniorUnfilled.items.map(i => ({ slotId: i.slotId, date: i.date, shiftCode: i.shiftCode, teamId: i.teamId ?? null, kind: 'senior' as const, message: i.message }))
  const general = check.generalUnfilled.items.map(i => ({ slotId: i.slotId, date: i.date, shiftCode: i.shiftCode, teamId: i.teamId ?? null, kind: 'general' as const, message: i.message }))
  return [...senior, ...general].sort((a, b) => a.date.localeCompare(b.date) || Number(b.kind === 'senior') - Number(a.kind === 'senior'))
}

const weekday = ['일', '월', '화', '수', '목', '금', '토']
/** "12월 9일 (수)" */
export function dayLabel(date: string) {
  const d = new Date(`${date}T00:00:00Z`)
  return `${d.getUTCMonth() + 1}월 ${d.getUTCDate()}일 (${weekday[d.getUTCDay()]})`
}
/** "2027년 1월" */
export const monthLabel = (month: string) => `${Number(month.slice(0, 4))}년 ${Number(month.slice(5, 7))}월`
