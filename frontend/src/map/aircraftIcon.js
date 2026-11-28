/**
 * Builds aircraft icons as signed-distance-field images, so one image can be tinted by altitude
 * (icon-color) and outlined when selected (icon-halo), all on the GPU.
 *
 * Encoding follows MapLibre/TinySDF: value = 255 - 255 * (d / RADIUS + CUTOFF), d = signed distance in px
 * (negative inside the shape), so the edge sits at ~191.
 */
const SIZE = 64
const RADIUS = 8
const CUTOFF = 0.25

function drawPlane(ctx) {
  // Points north (up), so icon-rotate = track works with rotation-alignment "map".
  const pts = [
    [0, -22], [3, -17], [3, -5], [21, 5], [21, 9], [3, 4], [3, 14], [8, 18], [8, 21],
    [0, 19], [-8, 21], [-8, 18], [-3, 14], [-3, 4], [-21, 9], [-21, 5], [-3, -5], [-3, -17],
  ]
  ctx.beginPath()
  pts.forEach(([x, y], i) => (i ? ctx.lineTo(SIZE / 2 + x, SIZE / 2 + y) : ctx.moveTo(SIZE / 2 + x, SIZE / 2 + y)))
  ctx.closePath()
  ctx.fill()
}

function drawDot(ctx) {
  ctx.beginPath()
  ctx.arc(SIZE / 2, SIZE / 2, 8, 0, Math.PI * 2)
  ctx.fill()
}

function toSdf(mask) {
  const inside = (x, y) => x >= 0 && y >= 0 && x < SIZE && y < SIZE && mask[(y * SIZE + x) * 4 + 3] > 127
  const out = new Uint8ClampedArray(SIZE * SIZE * 4)
  for (let y = 0; y < SIZE; y++) {
    for (let x = 0; x < SIZE; x++) {
      const isIn = inside(x, y)
      let best = RADIUS
      for (let dy = -RADIUS; dy <= RADIUS; dy++) {
        for (let dx = -RADIUS; dx <= RADIUS; dx++) {
          if (inside(x + dx, y + dy) !== isIn) {
            const d = Math.sqrt(dx * dx + dy * dy)
            if (d < best) best = d
          }
        }
      }
      const signed = isIn ? -(best - 0.5) : best - 0.5
      const v = 255 - 255 * (signed / RADIUS + CUTOFF)
      const i = (y * SIZE + x) * 4
      out[i] = out[i + 1] = out[i + 2] = 255
      out[i + 3] = Math.max(0, Math.min(255, v))
    }
  }
  return out
}

function build(draw) {
  const canvas = document.createElement('canvas')
  canvas.width = canvas.height = SIZE
  const ctx = canvas.getContext('2d', { willReadFrequently: true })
  ctx.fillStyle = '#fff'
  draw(ctx)
  const mask = ctx.getImageData(0, 0, SIZE, SIZE).data
  return { width: SIZE, height: SIZE, data: toSdf(mask) }
}

export function addAircraftIcons(map) {
  if (!map.hasImage('aircraft')) map.addImage('aircraft', build(drawPlane), { sdf: true, pixelRatio: 2 })
  if (!map.hasImage('aircraft-dot')) map.addImage('aircraft-dot', build(drawDot), { sdf: true, pixelRatio: 2 })
}
