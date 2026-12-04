#!/usr/bin/env node
/**
 * Slow viewers (HLD 4.5): clients that subscribe to a country-wide view and then stop reading. The server must
 * close them (send timeout) without slowing the others. Test YOUR OWN backend only.
 *
 * Run this next to scripts/loadtest-ws.mjs, which measures what the normal clients experience:
 *   node scripts/slowclient-test.mjs --clients 50 --duration 90 [--url ws://localhost:8081/ws/aircraft]
 * Reports how many of the stalled connections the server closed, and after how long.
 */
import net from 'node:net'
import crypto from 'node:crypto'

const args = { clients: 50, duration: 90, url: 'ws://localhost:8081/ws/aircraft' }
for (let i = 2; i < process.argv.length; i += 2) args[process.argv[i].replace(/^--/, '')] = process.argv[i + 1]
const url = new URL(args.url)
const clients = Number(args.clients)
const duration = Number(args.duration)

/** A masked text frame, as a browser would send it. */
function frame(text) {
  const payload = Buffer.from(text)
  const mask = crypto.randomBytes(4)
  const header = payload.length < 126
    ? Buffer.from([0x81, 0x80 | payload.length])
    : Buffer.from([0x81, 0x80 | 126, payload.length >> 8, payload.length & 255])
  const masked = Buffer.from(payload.map((b, i) => b ^ mask[i % 4]))
  return Buffer.concat([header, mask, masked])
}

const closedAfter = []
let opened = 0
const sockets = []

for (let n = 0; n < clients; n++) {
  const started = Date.now()
  const socket = net.connect({ host: url.hostname, port: Number(url.port || 80) })
  sockets.push(socket)
  socket.on('error', () => {})
  socket.on('connect', () => {
    socket.write(
      `GET ${url.pathname} HTTP/1.1\r\nHost: ${url.host}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n` +
        `Sec-WebSocket-Key: ${crypto.randomBytes(16).toString('base64')}\r\nSec-WebSocket-Version: 13\r\n\r\n`,
    )
  })
  socket.once('data', (data) => {
    if (!data.toString('latin1').startsWith('HTTP/1.1 101')) return
    opened++
    // A different box per client so nothing can be shared, all country-sized (the most data).
    const d = (n % 20) / 10
    socket.write(frame(JSON.stringify({
      type: 'SUBSCRIBE', subId: `slow${n}`, zoom: 6,
      bbox: { west: 66 + d, south: 8 + d, east: 96 + d, north: 36 + d },
    })))
    socket.pause() // never read again: the server's buffers fill up
  })
  // A paused socket does not report the end by itself; poll whether the server has closed it.
  const poll = setInterval(() => {
    socket.write(frame('{"type":"PING"}'), (err) => {
      if (err) {
        clearInterval(poll)
        closedAfter.push((Date.now() - started) / 1000)
      }
    })
  }, 2000)
  poll.unref()
}

setTimeout(() => {
  closedAfter.sort((a, b) => a - b)
  console.log(`stalled clients: ${clients}, connected: ${opened}, closed by the server: ${closedAfter.length}`)
  if (closedAfter.length) {
    console.log(`closed after (s): first ${closedAfter[0]}, median ${closedAfter[closedAfter.length >> 1]}, last ${closedAfter.at(-1)}`)
  }
  sockets.forEach((s) => s.destroy())
  process.exit(0)
}, duration * 1000)
