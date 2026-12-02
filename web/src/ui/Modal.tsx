import { useEffect, useRef, type ReactNode } from 'react'

/**
 * One modal for editing tools (간호사 등록, 경력순, 팀 설정 …). Closing never asks for confirmation: an unsaved
 * form is simply dropped. Irreversible actions keep their own confirmation inside the screen that owns them.
 */
export function Modal({ title, description, onClose, children, wide }: { title: string; description?: string; onClose: () => void; children: ReactNode; wide?: boolean }) {
  const ref = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const dialog = ref.current
    if (dialog && !dialog.open) {
      try { dialog.showModal() } catch { dialog.setAttribute('open', '') }
    }
    return () => { if (dialog?.open) dialog.close?.() }
  }, [])
  return <dialog ref={ref} className={`nf-modal${wide ? ' nf-modal-wide' : ''}`} aria-label={title} onCancel={e => { e.preventDefault(); onClose() }}
    onClick={e => { if (e.target === ref.current) onClose() }}>
    <div className="nf-modal-inner">
      <header className="nf-modal-head">
        <div><h2>{title}</h2>{description && <p>{description}</p>}</div>
        <button type="button" className="nf-modal-close" aria-label={`${title} 닫기`} onClick={onClose}>×</button>
      </header>
      <div className="nf-modal-body">{children}</div>
    </div>
  </dialog>
}
