import { type KeyboardEvent, type ReactNode, useEffect, useId, useRef } from 'react'

export function DecisionDialog({ open, title, description, children, confirmLabel = 'Подтвердить', cancelLabel = 'Отмена', danger = false, busy = false, confirmDisabled = false, onCancel, onConfirm }: {
  open: boolean
  title: string
  description?: string
  children?: ReactNode
  confirmLabel?: string
  cancelLabel?: string
  danger?: boolean
  busy?: boolean
  confirmDisabled?: boolean
  onCancel: () => void
  onConfirm: () => void | Promise<void>
}) {
  const titleId = useId()
  const descriptionId = useId()
  const dialogRef = useRef<HTMLElement | null>(null)

  useEffect(() => {
    if (!open) return
    const previouslyFocused = document.activeElement instanceof HTMLElement ? document.activeElement : null
    const dialog = dialogRef.current
    const first = dialog?.querySelector<HTMLElement>('input:not([disabled]), textarea:not([disabled]), select:not([disabled]), button:not([disabled])')
    window.setTimeout(() => (first || dialog)?.focus(), 0)
    return () => previouslyFocused?.focus()
  }, [open])

  if (!open) return null

  const keepFocusInside = (event: KeyboardEvent<HTMLElement>) => {
    if (event.key === 'Escape' && !busy) {
      event.preventDefault()
      onCancel()
      return
    }
    if (event.key !== 'Tab') return
    const focusable = [...(dialogRef.current?.querySelectorAll<HTMLElement>('input:not([disabled]), textarea:not([disabled]), select:not([disabled]), button:not([disabled]), a[href]') || [])]
    if (!focusable.length) return
    const first = focusable[0]
    const last = focusable[focusable.length - 1]
    if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last.focus() }
    else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first.focus() }
  }

  return <div className="dialog-backdrop" role="presentation" onMouseDown={event => { if (event.currentTarget === event.target && !busy) onCancel() }}>
    <section ref={dialogRef} className="decision-dialog" role="dialog" tabIndex={-1} aria-modal="true" aria-labelledby={titleId}
      aria-describedby={description ? descriptionId : undefined} onKeyDown={keepFocusInside}>
      <div><p className="eyebrow">Подтверждение действия</p><h2 id={titleId}>{title}</h2>{description && <p id={descriptionId} className="muted">{description}</p>}</div>
      {children && <div className="dialog-content">{children}</div>}
      <div className="dialog-actions">
        <button type="button" className="button button-ghost" disabled={busy} onClick={onCancel}>{cancelLabel}</button>
        <button type="button" className={`button ${danger ? 'button-ghost danger-button' : 'button-primary'}`} disabled={busy || confirmDisabled} onClick={() => void onConfirm()}>{busy ? 'Выполняем…' : confirmLabel}</button>
      </div>
    </section>
  </div>
}
