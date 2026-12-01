import { useEffect, useRef, type ReactNode } from 'react'
import { createPortal } from 'react-dom'
import closeIcon from '../assets/navigation/close.svg'
import './confirm-dialog.css'

export function FormSheet({ open, title, busy = false, onClose, children }: { open: boolean; title: string; busy?: boolean; onClose: () => void; children: ReactNode }) {
  const dialog = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const node = dialog.current
    if (!node) return
    if (open) {
      if (typeof node.showModal === 'function') node.showModal()
      else node.setAttribute('open', '')
    } else if (typeof node.close === 'function') node.close()
    else node.removeAttribute('open')
    return () => { if (typeof node.close === 'function') node.close() }
  }, [open])
  return createPortal(<dialog className="nf-dialog nf-form-sheet" aria-label={title} ref={dialog} onCancel={e => { e.preventDefault(); if (!busy) onClose() }}><header className="toolbar"><h2>{title}</h2><button type="button" className="nf-sheet-close" disabled={busy} aria-label="편집 닫기" onClick={onClose}><img src={closeIcon} width={24} height={24} alt="" /></button></header>{children}</dialog>, document.body)
}
