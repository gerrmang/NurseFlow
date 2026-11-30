import type { components } from './schema.gen'
import type { AuthorizedFetch } from './nurseflowApi'
import { ApiError, ClientErrorCode, readJson } from './http'

type S = components['schemas']
export type NightPolicy = S['NightPolicy']
export type NightPolicyInput = S['NightPolicyInput']
export type NightTerm = S['NightDedicatedTerm']
export interface Tagged<T> { value: T; etag: string }
export interface NightNurse { nurseId: string; displayName: string; eligible: boolean }

/** Field, label, unit, min, max (the OpenAPI NightPolicyInput ranges). */
export const nightPolicyFields = [
  ['sofNightThreshold', 'SOF가 필요한 월 Night 횟수', '회', 1, 31],
  ['sofDays', '기준 도달 시 같은 달 SOF 일수', '일', 0, 31],
  ['dedicatedHeadcount', 'Night 전담 인원', '명', 0, 50],
  ['dedicatedRotationMonths', '전담 순환 개월 수', '개월', 1, 12],
  ['dedicatedMinNights', '전담자 월 Night 최소 횟수', '회', 0, 31],
] as const

const object = (v: unknown): v is Record<string, unknown> => v !== null && typeof v === 'object'
const integer = (v: unknown, min = 0, max = Number.MAX_SAFE_INTEGER) => Number.isSafeInteger(v) && Number(v) >= min && Number(v) <= max
const month = (v: unknown) => typeof v === 'string' && /^\d{4}-(0[1-9]|1[0-2])$/.test(v)
const text = (v: unknown, max: number) => typeof v === 'string' && v.length > 0 && v.length <= max
const instant = (v: unknown) => typeof v === 'string' && Number.isFinite(Date.parse(v))
export function validNightPolicy(v: unknown): v is NightPolicyInput {
  return object(v) && nightPolicyFields.every(([key, , , min, max]) => integer(v[key], min, max))
}
const policy = (v: unknown) => validNightPolicy(v) && integer((v as Record<string, unknown>).policyRevision)
const term = (v: unknown) => object(v) && text(v.termId, 64) && text(v.nurseId, 64) && month(v.startMonth) && month(v.plannedEndMonth) && month(v.endMonth) &&
  ['ACTIVE', 'SHORTENED', 'CANCELLED'].includes(String(v.status)) && instant(v.createdAt) && (v.endedAt == null || instant(v.endedAt))
export const policyInput = (p: NightPolicy): NightPolicyInput => Object.fromEntries(nightPolicyFields.map(([key]) => [key, p[key]])) as NightPolicyInput

/** Admin Night settings (B7c): the ward SOF/Night-dedicated policy and per-nurse dedicated terms. The server validates every value. */
export function createNightSettingsApi(fetch: AuthorizedFetch, wardId: string) {
  const base = `/wards/${encodeURIComponent(wardId)}`
  async function read<T>(path: string, valid: (v: unknown) => boolean, init?: RequestInit): Promise<{ value: T; response: Response }> {
    const response = await fetch(path, init)
    const value = await readJson<unknown>(response)
    if (!valid(value)) throw new ApiError(0, ClientErrorCode.INVALID_RESPONSE)
    return { value: value as T, response }
  }
  async function tagged<T>(path: string, valid: (v: unknown) => boolean, init?: RequestInit): Promise<Tagged<T>> {
    const { value, response } = await read<T>(path, valid, init)
    const etag = response.headers.get('ETag')
    if (!etag || !/^"[^"\r\n]+"$/.test(etag)) throw new ApiError(0, ClientErrorCode.INVALID_RESPONSE)
    return { value, etag }
  }
  const post = (body: unknown): RequestInit => ({ method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })
  return {
    policy: () => tagged<NightPolicy>(`${base}/night-policy`, policy),
    savePolicy: (input: NightPolicyInput, etag: string) => tagged<NightPolicy>(`${base}/night-policy`, policy, { method: 'PUT', headers: { 'Content-Type': 'application/json', 'If-Match': etag }, body: JSON.stringify(input) }),
    terms: async (includeCancelled: boolean) => (await read<{ items: NightTerm[] }>(`${base}/night-dedicated-terms?includeCancelled=${includeCancelled}`, v => object(v) && Array.isArray(v.items) && v.items.every(term))).value.items,
    /** Repeating the same nurse/start/end returns the existing active term, so a retry after a lost response cannot duplicate it. */
    createTerm: async (nurseId: string, startMonth: string, endMonth: string | null) => (await read<NightTerm>(`${base}/night-dedicated-terms`, term, post({ nurseId, startMonth, endMonth }))).value,
    /** Sending the current end month again returns the record unchanged, so this is also safe to repeat. */
    endTerm: async (termId: string, lastMonth: string) => (await read<NightTerm>(`${base}/night-dedicated-terms/${encodeURIComponent(termId)}/end`, term, post({ lastMonth }))).value,
    nurses: async () => (await read<{ items: NightNurse[] }>(`${base}/roster-eligibility`, v => object(v) && Array.isArray(v.items) && v.items.every(i => object(i) && text(i.nurseId, 64) && text(i.displayName, 100) && typeof i.eligible === 'boolean'))).value.items,
  }
}
export type NightSettingsApi = ReturnType<typeof createNightSettingsApi>
