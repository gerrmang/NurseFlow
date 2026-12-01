/** Unknown/custom server codes keep their own label and a neutral treatment. */
export function ShiftChip({ code, leave = false }: { code: string; leave?: boolean }) {
  const known = ['D', 'E', 'N', 'OF', 'SOF', 'VY', 'AM', 'PM'].includes(code)
  return <span className={`shift-chip shift-${leave ? 'vy' : known ? code.toLowerCase() : 'custom'}`}>{code}</span>
}
