// The demo clock (spec "demo clock" §5.4): on a demo server the API may run ahead of real time and says by how much
// in the X-Demo-Offset header. While it does, `Date.now()` and `new Date()` with no argument run ahead too, so every
// countdown and "today" of the app matches the server; dates built from a value are never moved.
const RealDate = globalThis.Date
let offsetMs = 0
let demoServer = false
const listeners = new Set()

class DemoDate extends RealDate {
  constructor(...args) {
    if (args.length === 0) super(RealDate.now() + offsetMs)
    else super(...args)
  }

  static now() {
    return RealDate.now() + offsetMs
  }

  // A date made before the clock moved is a real Date and must still pass `instanceof Date`.
  static [Symbol.hasInstance](value) {
    return value instanceof RealDate
  }
}

/** Seconds the demo clock runs ahead (0: real time). */
export function demoOffset() {
  return offsetMs / 1000
}

/** Whether the API is a demo server (it sends X-Demo-Offset, 0 at real time): the apps then show the system clock. */
export function isDemoServer() {
  return demoServer
}

/**
 * Sets what the API said: the offset (0, or anything that is not a number, gives the real `Date` back) and whether it
 * is a demo server (the header was there).
 */
export function setDemoOffset(seconds, { demoServer: server = false } = {}) {
  const next = Number.isFinite(seconds) && seconds > 0 ? Math.round(seconds) * 1000 : 0
  if (next === offsetMs && server === demoServer) return
  offsetMs = next
  demoServer = server
  globalThis.Date = offsetMs === 0 ? RealDate : DemoDate
  listeners.forEach((fn) => fn({ seconds: offsetMs / 1000, demoServer }))
}

/** Calls `fn({ seconds, demoServer })` whenever either changes; returns the function that stops it. */
export function subscribeDemoOffset(fn) {
  listeners.add(fn)
  return () => listeners.delete(fn)
}
