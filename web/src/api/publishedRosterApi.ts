import { readJson } from './http'
import type { AuthorizedFetch } from './nurseflowApi'
import type { components } from './schema.gen'

export type PersonalCalendar = components['schemas']['PublishedPersonalCalendar']
export type WardCalendar = components['schemas']['PublishedWardCalendar']
export interface PublishedRosterApi {
  mine(wardId: string, month: string): Promise<PersonalCalendar>
  ward(wardId: string, month: string): Promise<WardCalendar>
}

export function createPublishedRosterApi(fetch: AuthorizedFetch): PublishedRosterApi {
  const path = (wardId: string, month: string, mine: boolean) =>
    `/wards/${encodeURIComponent(wardId)}/published-rosters${mine ? '/mine' : ''}?month=${encodeURIComponent(month)}`
  return {
    // A server from before explicit rest days omits the list: treat that as no rest days, never as OFF everywhere.
    mine: async (wardId, month) => withRests(await readJson<PersonalCalendar>(await fetch(path(wardId, month, true)))),
    ward: async (wardId, month) => withRests(await readJson<WardCalendar>(await fetch(path(wardId, month, false)))),
  }
}

function withRests<T extends { restDays?: unknown[] }>(calendar: T): T {
  return Array.isArray(calendar.restDays) ? calendar : { ...calendar, restDays: [] }
}
