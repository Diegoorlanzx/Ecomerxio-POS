import { useEffect, useRef } from 'react'

/**
 * Refresco automático que no gasta la base cuando nadie está mirando: cada llamada pasa por el servidor y la base,
 * así que una caja abierta todo el día con refrescos cada pocos segundos eran miles de consultas.
 *
 * - Pestaña oculta: se pausa (o va más lento con `whenHidden`).
 * - Sin uso (sin mouse, teclado ni toque) por `idleAfter`: se pausa, si `pauseWhenIdle` (las pantallas de pared, como
 *   la cocina, lo apagan porque nadie las toca).
 * - Al volver a la pestaña o al tocar la pantalla tras la pausa: refresca de una vez.
 */
export interface PollingOptions {
  /** Cada cuánto con la pestaña a la vista (ms). */
  every: number
  /** Con la pestaña oculta: 'pause' (por defecto) o cada cuánto (ms), para avisos con sonido que no deben perderse. */
  whenHidden?: 'pause' | number
  /** Pausar tras un rato sin usar la pantalla (por defecto sí). */
  pauseWhenIdle?: boolean
  /** Sin uso por cuánto tiempo se considera inactiva (ms, por defecto 5 minutos). */
  idleAfter?: number
  /** Falso = no refresca (p. ej. sin internet o sin cuenta abierta). */
  enabled?: boolean
}

const IDLE_DEFAULT = 5 * 60_000
let lastActivity = Date.now()
const wakeListeners = new Set<() => void>()
let listening = false

function listen() {
  if (listening || typeof window === 'undefined') return
  listening = true
  const mark = () => {
    const wasIdleFor = Date.now() - lastActivity
    lastActivity = Date.now()
    // Volvió después de un rato: quien estaba pausado refresca ya (cada uno decide con su propio idleAfter).
    if (wasIdleFor > 30_000) wakeListeners.forEach((f) => f())
  }
  for (const ev of ['pointerdown', 'keydown', 'touchstart', 'wheel']) window.addEventListener(ev, mark, { passive: true })
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible') {
      lastActivity = Date.now()
      wakeListeners.forEach((f) => f())
    }
  })
}

/** `fn` debe ser estable (useCallback): cuando cambia (otro filtro, otra fecha…) se refresca de una vez. */
export function usePolling(fn: () => void, { every, whenHidden = 'pause', pauseWhenIdle = true, idleAfter = IDLE_DEFAULT, enabled = true }: PollingOptions) {
  const fnRef = useRef(fn)
  fnRef.current = fn
  const firstFn = useRef(true)

  // Cambió lo que se consulta (p. ej. la estación de cocina o la pestaña de pedidos): refrescar ya, como antes.
  useEffect(() => {
    if (firstFn.current) {
      firstFn.current = false
      return
    }
    if (enabled) fn()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [fn])

  useEffect(() => {
    if (!enabled) return
    listen()
    let timer: number | undefined
    let lastRun = 0
    let stopped = false

    const paused = () => {
      if (document.visibilityState === 'hidden') return whenHidden === 'pause'
      return pauseWhenIdle && Date.now() - lastActivity > idleAfter
    }
    const interval = () => (document.visibilityState === 'hidden' && typeof whenHidden === 'number' ? whenHidden : every)
    const run = () => {
      lastRun = Date.now()
      fnRef.current()
    }
    const schedule = () => {
      if (stopped) return
      window.clearTimeout(timer)
      timer = window.setTimeout(() => {
        if (!paused()) run()
        schedule()
      }, interval())
    }
    // Al volver: si lo último quedó viejo, refrescar ya y reprogramar desde ahora.
    const wake = () => {
      if (stopped || paused()) return
      if (Date.now() - lastRun >= every) run()
      schedule()
    }

    run()
    schedule()
    wakeListeners.add(wake)
    return () => {
      stopped = true
      window.clearTimeout(timer)
      wakeListeners.delete(wake)
    }
  }, [every, whenHidden, pauseWhenIdle, idleAfter, enabled])
}
