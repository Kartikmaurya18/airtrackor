/** Date and time as typed into a "datetime-local" box, read and written in Indian Standard Time (the app's clock). */

const PARTS = new Intl.DateTimeFormat('en-GB', {
  timeZone: 'Asia/Kolkata',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
})

/** Epoch ms -> "2026-12-06T10:30" (IST), the format of a datetime-local input. */
export function msToIstInput(ms) {
  if (ms == null || !Number.isFinite(ms)) return ''
  const p = Object.fromEntries(PARTS.formatToParts(new Date(ms)).map((x) => [x.type, x.value]))
  return `${p.year}-${p.month}-${p.day}T${p.hour}:${p.minute}`
}

/** "2026-12-06T10:30" (IST) -> epoch ms, or null when the text is not a complete date and time. */
export function istInputToMs(text) {
  if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(text ?? '')) return null
  const ms = Date.parse(`${text}:00+05:30`)
  return Number.isFinite(ms) ? ms : null
}
