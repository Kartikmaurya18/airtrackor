/** Feed and connection warnings. The map keeps showing (aging) data; nothing is invented. */
export default function Banner({ status }) {
  let message = null
  let tone = 'amber'
  if (status.connection === 'reconnecting' || status.connection === 'closed') {
    message = 'Connection to AeroTrack lost. Reconnecting… Positions on screen are ageing.'
    tone = 'red'
  } else if (status.feed?.status === 'DELAYED') {
    message = `Feed delayed: no fresh data from ${status.source?.id ?? 'the provider'}. Aircraft fade, then disappear, as their positions age.`
  }
  if (!message) return null
  const colors = tone === 'red' ? 'bg-red-600 text-white' : 'bg-amber-400 text-amber-950'
  return (
    <div role="status" className={`pointer-events-auto rounded-lg px-4 py-2 text-sm font-medium shadow-lg ${colors}`}>
      {message}
    </div>
  )
}
