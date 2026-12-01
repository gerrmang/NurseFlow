/** A navigation preference; always verify membership using the current account before opening it. */
export function recentWard(userId: string): string | null {
  try { return localStorage.getItem(`nurseflow.ward.${userId}`) } catch { return null }
}
export function rememberWard(userId: string, wardId: string) {
  try { localStorage.setItem(`nurseflow.ward.${userId}`, wardId) } catch { /* Storage is optional. */ }
}
