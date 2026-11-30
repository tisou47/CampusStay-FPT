// The demo clock (spec "demo clock" §5.4): on a demo server the API may run ahead of real time and says by how much
// in the X-Demo-Offset header. While it does, `Date.now()` and `new Date()` with no argument run ahead too, so every
// countdown and "today" of the app matches the server; dates built from a value are never moved.
const RealDate = globalThis.Date
let offsetMs = 0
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

/** Sets the offset read from the API; 0 (or anything that is not a number) gives the real `Date` back. */
export function setDemoOffset(seconds) {
  const next = Number.isFinite(seconds) && seconds > 0 ? Math.round(seconds) * 1000 : 0
  if (next === offsetMs) return
  offsetMs = next
  globalThis.Date = offsetMs === 0 ? RealDate : DemoDate
  listeners.forEach((fn) => fn(offsetMs / 1000))
}

/** Calls `fn(seconds)` whenever the offset changes; returns the function that stops it. */
export function subscribeDemoOffset(fn) {
  listeners.add(fn)
  return () => listeners.delete(fn)
}
