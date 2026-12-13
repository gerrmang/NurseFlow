import { ApiError, asApiError } from '../api/http'
import type { RevisionApi, RevisionHistory, PersonalChanges, WardChanges } from '../api/revisionApi'
import type { RosterMode } from './PublishedRosterStore'
import { publicationTime, shiftTime } from './calendar'
import { revisionRows } from './revisionRows'

export interface RevisionState {
  status: 'loading' | 'ready' | 'error'
  history: RevisionHistory | null
  changes: PersonalChanges | WardChanges | null
  error: { status: number; code: string } | null
}
/** One instance for one calendar snapshot. Never mix publications read across a re-publication. */
export class RevisionStore {
  private state: RevisionState = { status: 'loading', history: null, changes: null, error: null }
  private ticket = 0
  private listeners = new Set<() => void>()
  constructor(private api: RevisionApi, private wardId: string, private month: string, private mode: RosterMode, private revision: number) {}
  getState = () => this.state
  subscribe = (listener: () => void) => { this.listeners.add(listener); return () => { this.listeners.delete(listener) } }
  private set(state: RevisionState) { this.state = state; this.listeners.forEach(listener => listener()) }
  stop = () => { ++this.ticket }
  load = async () => {
    const ticket = ++this.ticket
    this.set({ status: 'loading', history: null, changes: null, error: null })
    try {
      const history = await this.api.history(this.wardId, this.month)
      if (ticket !== this.ticket) return
      const changes = await this.api[this.mode](this.wardId, this.month)
      if (ticket !== this.ticket) return
      if (history.wardId !== this.wardId || history.month !== this.month || changes.wardId !== this.wardId || changes.month !== this.month || !Array.isArray(history.items) || !Array.isArray(changes.changes)) throw new ApiError(0, 'INVALID_RESPONSE')
      try {
        if (this.mode === 'ward' && !Array.isArray((changes as WardChanges).changedDates)) throw new Error()
        for (const item of history.items) {
          if (!Number.isInteger(item.revision) || typeof item.current !== 'boolean') throw new Error()
          publicationTime(item.publishedAt, changes.timeZone)
        }
        for (const row of revisionRows(changes)) {
          if (!row.date.startsWith(`${this.month}-`) || new Date(`${row.date}T00:00:00Z`).toISOString().slice(0, 10) !== row.date) throw new Error()
          for (const shift of [...row.before, ...row.after]) {
            if (typeof shift.code !== 'string' || !shift.code || Date.parse(shift.start) >= Date.parse(shift.end)) throw new Error()
            shiftTime(shift.start, shift.end, changes.timeZone)
          }
        }
      } catch { throw new ApiError(0, 'INVALID_RESPONSE') }
      const current = history.items.filter(item => item.current)
      const previous = history.items.filter(item => !item.current)[0]
      if (current.length !== 1 || current[0]!.revision !== this.revision || changes.revision !== this.revision || (changes.previousRevision ?? null) !== (previous?.revision ?? null)) throw new ApiError(409, 'PUBLICATION_CHANGED')
      if (changes.previousRevision == null && changes.changes.length !== 0) throw new ApiError(0, 'INVALID_RESPONSE')
      this.set({ status: 'ready', history, changes, error: null })
    } catch (error) {
      if (ticket !== this.ticket) return
      const problem = asApiError(error)
      this.set({ status: 'error', history: null, changes: null, error: { status: problem.status, code: problem.code } })
    }
  }
}
