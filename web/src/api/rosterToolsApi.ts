import type { components } from './schema.gen'
import type { AuthorizedFetch } from './nurseflowApi'
import { ApiError, ClientErrorCode, readJson } from './http'

type S = components['schemas']
export type RestDay = S['RosterRestDay']
export type HourDiagnostics = S['RosterHourDiagnostics']
export type MyStaffProfile = S['MyStaffProfile']

const object = (v: unknown): v is Record<string, unknown> => v !== null && typeof v === 'object'
const restDays = (v: unknown): v is { items: RestDay[] } => object(v) && Array.isArray(v.items) &&
  v.items.every(d => object(d) && typeof d.nurseId === 'string' && typeof d.date === 'string' && (d.kind === 'OF' || d.kind === 'SOF'))

async function tagged<T>(response: Response, valid: (v: unknown) => boolean): Promise<{ value: T; etag: string }> {
  const value = await readJson<unknown>(response)
  const etag = response.headers.get('ETag')
  if (!valid(value) || !etag) throw new ApiError(0, ClientErrorCode.INVALID_RESPONSE)
  return { value: value as T, etag }
}

/**
 * Roster checks that had no screen yet: explicit rest days (OF/SOF, the only days that reset the consecutive-work
 * count), the admin's per-nurse hour diagnostics, and the nurse's own record. The server validates and owns every value.
 */
export function createRosterToolsApi(fetch: AuthorizedFetch) {
  const roster = (id: string) => `/rosters/${encodeURIComponent(id)}`
  return {
    restDays: async (rosterId: string) => tagged<{ items: RestDay[] }>(await fetch(`${roster(rosterId)}/rest-days`), restDays),
    saveRestDays: async (rosterId: string, items: RestDay[], etag: string) => tagged<{ items: RestDay[] }>(await fetch(`${roster(rosterId)}/rest-days`, {
      method: 'PUT', headers: { 'Content-Type': 'application/json', 'If-Match': etag },
      body: JSON.stringify({ items: items.map(({ nurseId, date, kind }) => ({ nurseId, date, kind })) }),
    }), restDays),
    hourDiagnostics: async (rosterId: string) => {
      const value = await readJson<HourDiagnostics>(await fetch(`${roster(rosterId)}/hour-diagnostics`))
      if (!object(value) || !Array.isArray(value.items)) throw new ApiError(0, ClientErrorCode.INVALID_RESPONSE)
      return value
    },
    myProfile: async (wardId: string) => {
      const value = await readJson<MyStaffProfile>(await fetch(`/wards/${encodeURIComponent(wardId)}/my-profile`))
      if (!object(value) || typeof value.displayName !== 'string') throw new ApiError(0, ClientErrorCode.INVALID_RESPONSE)
      return value
    },
  }
}
