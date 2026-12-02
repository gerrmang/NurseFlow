import { readJson } from './http'
import type { AuthorizedFetch } from './nurseflowApi'
import type { components } from './schema.gen'

export type RevisionHistory = components['schemas']['PublishedRevisionHistory']
export type PersonalChanges = components['schemas']['PublishedPersonalChanges']
export type WardChanges = components['schemas']['PublishedWardChanges']
export interface RevisionApi {
  history(wardId: string, month: string): Promise<RevisionHistory>
  mine(wardId: string, month: string): Promise<PersonalChanges>
  ward(wardId: string, month: string): Promise<WardChanges>
}
export function createRevisionApi(fetch: AuthorizedFetch): RevisionApi {
  const get = async <T>(ward: string, month: string, suffix: string): Promise<T> => readJson<T>(await fetchResponse(ward, month, suffix))
  async function fetchResponse(ward: string, month: string, suffix: string): Promise<Response> {
    return fetch(`/wards/${encodeURIComponent(ward)}/published-rosters/${suffix}?month=${encodeURIComponent(month)}`)
  }
  return {
    history: (ward, month) => get(ward, month, 'history'),
    mine: (ward, month) => get(ward, month, 'mine/changes'),
    ward: (ward, month) => get(ward, month, 'changes'),
  }
}
