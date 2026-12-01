import { useEffect, useRef, type ReactNode } from 'react'
import './confirm-dialog.css'

export function ConfirmDialog({ title, children, busy = false, confirmDisabled = false, confirmLabel = '확인하고 저장', onConfirm, onClose }: { title: string; children: ReactNode; busy?: boolean; confirmDisabled?: boolean; confirmLabel?: string; onConfirm: () => void; onClose: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null)
  const cancel = useRef<HTMLButtonElement>(null)
  useEffect(() => {
    const node = dialog.current
    if (!node) return
    if (typeof node.showModal === 'function') node.showModal()
    else node.setAttribute('open', '')
    cancel.current?.focus()
    return () => { if (typeof node.close === 'function') node.close() }
  }, [])
  return <dialog className="nf-dialog" aria-label={title} ref={dialog} onCancel={e => { e.preventDefault(); if (!busy) onClose() }}>
    <h2>{title}</h2><div className="nf-dialog-body">{children}</div><div className="actions"><button disabled={busy || confirmDisabled} onClick={onConfirm}>{confirmLabel}</button><button ref={cancel} className="secondary" disabled={busy} onClick={onClose}>취소</button></div>
  </dialog>
}
