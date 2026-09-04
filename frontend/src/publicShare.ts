import { api } from './api'
import type { PublicSettlement } from './types'

export async function copyText(value: string): Promise<void> {
  if (navigator.clipboard?.writeText) {
    await navigator.clipboard.writeText(value)
    return
  }
  const textarea = document.createElement('textarea')
  textarea.value = value
  textarea.setAttribute('readonly', '')
  textarea.style.position = 'fixed'
  textarea.style.opacity = '0'
  document.body.appendChild(textarea)
  textarea.select()
  const copied = document.execCommand('copy')
  document.body.removeChild(textarea)
  if (!copied) throw new Error('Браузер не разрешил скопировать текст')
}

export async function sharePublicResult(publicSlug: string, publicUrl: string, sessionId?: string): Promise<string> {
  if (!publicUrl) throw new Error('Backend не выдал публичную ссылку для этого результата')
  const endpoint = sessionId ? `/public/${publicSlug}/sessions/${sessionId}` : `/public/${publicSlug}`
  const data = await api<PublicSettlement>(endpoint)
  const url = new URL(publicUrl, window.location.origin).toString()
  const clipboardText = `${data.share.text}\n${url}`
  if (navigator.share) {
    try {
      await navigator.share({ title: data.share.title, text: data.share.text, url })
      return 'Открыто меню отправки жителям.'
    } catch (caught) {
      if (caught instanceof DOMException && caught.name === 'AbortError') return ''
    }
  }
  await copyText(clipboardText)
  return 'Готовое сообщение и ссылка скопированы.'
}
