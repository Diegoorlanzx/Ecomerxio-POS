import { useCallback, useEffect, useRef, useState } from 'react'

/**
 * Arrastrar y soltar que sirve con mouse y con el dedo (pantallas táctiles de cocina, tablets de meseros).
 * Con mouse arranca al mover unos píxeles; con el dedo, al dejarlo quieto un momento (así deslizar sigue haciendo
 * scroll). Las zonas donde se puede soltar llevan `data-drop="<destino>"`; lo que tenga `data-nodrag` (botones dentro
 * de la tarjeta) no inicia el arrastre. Un toque corto sigue siendo un clic normal.
 */
export interface DragState<T> {
  item: T
  x: number
  y: number
  /** Desfase entre el dedo y la esquina de la tarjeta, para que la copia no "salte". */
  offsetX: number
  offsetY: number
  width: number
  over: string | null
}

const HOLD_MS = 220
const MOUSE_SLOP = 6
const TOUCH_SLOP = 9

export function useDragDrop<T>(onDrop: (item: T, target: string) => void) {
  const [drag, setDrag] = useState<DragState<T> | null>(null)
  const active = useRef(false)
  const dropRef = useRef(onDrop)
  dropRef.current = onDrop
  const cleanup = useRef<(() => void) | null>(null)

  useEffect(() => () => cleanup.current?.(), [])

  const start = useCallback((e: React.PointerEvent<HTMLElement>, item: T) => {
    if (e.button !== 0 || (e.target as HTMLElement).closest('[data-nodrag]')) return
    cleanup.current?.()
    const el = e.currentTarget
    const rect = el.getBoundingClientRect()
    const sx = e.clientX
    const sy = e.clientY
    const touch = e.pointerType !== 'mouse'
    let last = { x: sx, y: sy }
    let timer: ReturnType<typeof setTimeout> | null = null

    const overAt = (x: number, y: number) => {
      const hit = document.elementFromPoint(x, y)?.closest('[data-drop]')
      return hit?.getAttribute('data-drop') ?? null
    }
    const activate = () => {
      active.current = true
      navigator.vibrate?.(15)
      document.body.style.userSelect = 'none'
      setDrag({ item, x: last.x, y: last.y, offsetX: sx - rect.left, offsetY: sy - rect.top, width: rect.width, over: overAt(last.x, last.y) })
    }
    const move = (ev: PointerEvent) => {
      last = { x: ev.clientX, y: ev.clientY }
      const dist = Math.hypot(ev.clientX - sx, ev.clientY - sy)
      if (!active.current) {
        if (touch) {
          // Se movió antes de sostener: es un scroll, no un arrastre.
          if (dist > TOUCH_SLOP) finish(false)
        } else if (dist > MOUSE_SLOP) activate()
        return
      }
      setDrag((d) => (d ? { ...d, x: ev.clientX, y: ev.clientY, over: overAt(ev.clientX, ev.clientY) } : d))
    }
    // Con el arrastre activo el dedo no debe mover la página.
    const blockScroll = (ev: TouchEvent) => {
      if (active.current) ev.preventDefault()
    }
    const blockMenu = (ev: Event) => {
      if (active.current || timer) ev.preventDefault()
    }
    const finish = (drop: boolean, ev?: PointerEvent) => {
      if (timer) clearTimeout(timer)
      timer = null
      window.removeEventListener('pointermove', move)
      window.removeEventListener('pointerup', up)
      window.removeEventListener('pointercancel', cancel)
      window.removeEventListener('touchmove', blockScroll)
      window.removeEventListener('contextmenu', blockMenu)
      cleanup.current = null
      if (!active.current) return
      active.current = false
      document.body.style.userSelect = ''
      const target = drop && ev ? overAt(ev.clientX, ev.clientY) : null
      setDrag(null)
      // El clic que el navegador manda al soltar no debe "tocar" la tarjeta.
      const swallow = (c: Event) => {
        c.stopPropagation()
        c.preventDefault()
      }
      window.addEventListener('click', swallow, { capture: true, once: true })
      setTimeout(() => window.removeEventListener('click', swallow, { capture: true }), 50)
      if (target) dropRef.current(item, target)
    }
    const up = (ev: PointerEvent) => finish(true, ev)
    const cancel = () => finish(false)

    if (touch) timer = setTimeout(() => ((timer = null), activate()), HOLD_MS)
    window.addEventListener('pointermove', move)
    window.addEventListener('pointerup', up)
    window.addEventListener('pointercancel', cancel)
    window.addEventListener('touchmove', blockScroll, { passive: false })
    window.addEventListener('contextmenu', blockMenu)
    cleanup.current = () => finish(false)
  }, [])

  return { drag, start }
}
