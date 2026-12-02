/**
 * The ward a user opened last in this browser, so sign-in can open it first (Figma L1-5).
 * Only the ward id is stored, per user; storage that is blocked or empty just means "ask again".
 */
const key = (userId: string) => `nurseflow.lastWard.${userId}`

export function lastWardId(userId: string): string | null {
  try { return window.localStorage.getItem(key(userId)) } catch { return null }
}

export function rememberWard(userId: string, wardId: string): void {
  try { window.localStorage.setItem(key(userId), wardId) } catch { /* convenience only */ }
}
