/**
 * "지금 적용 중인 값" for a settings screen (who: the ward admin; why: know what the next 자동배치 will use
 * without reading every form). The note says when a change takes effect.
 */
export function AppliedSummary({ items, note }: { items: string[]; note?: string }) {
  return <section className="applied-summary" aria-label="지금 적용 중인 설정">
    <p className="applied-title">지금 적용 중</p>
    <ul>{items.map(item => <li key={item}>{item}</li>)}</ul>
    {note && <p className="applied-note">{note}</p>}
  </section>
}
