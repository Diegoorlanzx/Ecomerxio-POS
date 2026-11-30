import { useRef, useState } from 'react'
import { Icon } from '../../components/ui'
import { money } from '../../lib/format'
import { TABLE_STATE, type DiningTableDto, type TableShape } from '../../lib/restaurantTypes'

/** Posición en el plano (centro de la mesa, en % del ancho y del alto del salón). */
export interface Spot {
  x: number
  y: number
  shape: TableShape
}

/** Tamaño de la mesa dibujada, en % del ancho del plano (el alto sale de la forma). */
function sizeOf(shape: TableShape, seats: number) {
  const big = seats > 6 ? 1.25 : seats <= 2 ? 0.85 : 1
  if (shape === 'LARGA') return { w: 17 * big, ratio: 1.9 }
  return { w: 10 * big, ratio: 1 }
}

/**
 * Las mesas que todavía no se han ubicado se acomodan solas en una cuadrícula (en el orden de la lista), sin
 * encimarse con las que ya tienen lugar. Así el plano nunca sale vacío y el dueño solo arrastra lo que quiera mover.
 */
export function layoutSpots(tables: DiningTableDto[]): Map<number, Spot> {
  const out = new Map<number, Spot>()
  const free = tables.filter((t) => t.posX == null || t.posY == null)
  tables.forEach((t) => t.posX != null && t.posY != null && out.set(t.id, { x: Number(t.posX), y: Number(t.posY), shape: t.shape }))
  const cols = 6
  const rows = Math.max(1, Math.ceil((free.length + out.size) / cols))
  const stepY = Math.min(22, 84 / rows)
  let slot = 0
  for (const t of free) {
    // Busca el siguiente hueco de la cuadrícula que no choque con una mesa ya ubicada.
    for (;;) {
      const x = 9 + (slot % cols) * 16.4
      const y = 12 + Math.floor(slot / cols) * stepY
      slot++
      const clash = [...out.values()].some((s) => Math.abs(s.x - x) < 9 && Math.abs(s.y - y) < 12)
      if (!clash || slot > 400) {
        out.set(t.id, { x, y: Math.min(y, 92), shape: t.shape })
        break
      }
    }
  }
  return out
}

const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v))

/** En el plano cabe poco: "Mesa 12" se muestra como "12" (el resto de nombres, completos). */
export const shortName = (name: string) => name.replace(/^mesa\s+/i, '').trim() || name

/**
 * Plano de un salón. En modo normal cada mesa se toca para abrirla o entrar a su cuenta; en modo "organizar" se
 * arrastra (con el dedo o el mouse) a su lugar y se le cambia la forma.
 */
export function FloorPlan({
  tables,
  spots,
  editing,
  selected,
  highlight,
  onTap,
  onMove,
  onSelect,
  isOthers,
}: {
  tables: DiningTableDto[]
  spots: Map<number, Spot>
  editing: boolean
  selected?: number | null
  highlight?: Set<number>
  onTap: (t: DiningTableDto) => void
  onMove?: (id: number, s: Spot) => void
  onSelect?: (id: number | null) => void
  isOthers: (t: DiningTableDto) => boolean
}) {
  const ref = useRef<HTMLDivElement>(null)
  const [moving, setMoving] = useState<number | null>(null)
  const grab = useRef<{ id: number; dx: number; dy: number; moved: boolean; sx: number; sy: number } | null>(null)

  function down(e: React.PointerEvent<HTMLButtonElement>, t: DiningTableDto) {
    if (!editing || !ref.current) return
    const box = ref.current.getBoundingClientRect()
    const s = spots.get(t.id)!
    // Desfase entre el dedo y el centro de la mesa (para que no salte al tocarla por un borde).
    grab.current = {
      id: t.id,
      dx: ((e.clientX - box.left) / box.width) * 100 - s.x,
      dy: ((e.clientY - box.top) / box.height) * 100 - s.y,
      moved: false,
      sx: e.clientX,
      sy: e.clientY,
    }
    e.currentTarget.setPointerCapture(e.pointerId)
    onSelect?.(t.id)
  }
  function move(e: React.PointerEvent<HTMLButtonElement>, t: DiningTableDto) {
    const g = grab.current
    if (!g || g.id !== t.id || !ref.current) return
    if (!g.moved && Math.hypot(e.clientX - g.sx, e.clientY - g.sy) < 4) return
    g.moved = true
    setMoving(t.id)
    const box = ref.current.getBoundingClientRect()
    const s = spots.get(t.id)!
    const { w, ratio } = sizeOf(s.shape, t.seats)
    const halfW = w / 2
    const halfH = ((w / ratio) * box.width) / box.height / 2
    // Se ajusta a una cuadrícula de 1 % para que las mesas queden alineadas.
    // A la derecha deja un margen para los avisos que van al lado de la mesa.
    const x = Math.round(clamp(((e.clientX - box.left) / box.width) * 100 - g.dx, halfW + 0.5, 100 - halfW - 2))
    const y = Math.round(clamp(((e.clientY - box.top) / box.height) * 100 - g.dy, halfH, 100 - halfH))
    if (x !== s.x || y !== s.y) onMove?.(t.id, { ...s, x, y })
  }
  function up() {
    grab.current = null
    setMoving(null)
  }

  return (
    <div className="-mx-1 overflow-x-auto px-1 pb-1">
      <div
        ref={ref}
        onPointerDown={(e) => editing && e.target === e.currentTarget && onSelect?.(null)}
        className={`relative aspect-[16/10] min-w-[700px] overflow-hidden rounded-2xl border ${
          editing ? 'border-primary border-dashed bg-[radial-gradient(circle,var(--color-line)_1px,transparent_1px)] [background-size:20px_20px]' : 'border-line bg-canvas'
        }`}
      >
        {tables.map((t) => {
          const s = spots.get(t.id)
          if (!s) return null
          const { w, ratio } = sizeOf(s.shape, t.seats)
          const st = TABLE_STATE[t.state]
          const total = t.accounts.reduce((sum, a) => sum + Number(a.total), 0)
          const minutes = Math.max(0, ...t.accounts.map((a) => a.minutes))
          const ready = t.accounts.reduce((sum, a) => sum + a.ready, 0)
          const pending = t.accounts.reduce((sum, a) => sum + a.pendingToSend, 0)
          const faded = !editing && isOthers(t)
          const sel = editing && selected === t.id
          return (
            <button
              key={t.id}
              type="button"
              aria-label={`${t.name}: ${st.label}${total ? `, ${money(total)}` : ''}`}
              onClick={() => !editing && onTap(t)}
              onPointerDown={(e) => down(e, t)}
              onPointerMove={(e) => move(e, t)}
              onPointerUp={up}
              onPointerCancel={up}
              style={{ left: `${s.x}%`, top: `${s.y}%`, width: `${w}%`, aspectRatio: String(ratio) }}
              className={`absolute flex -translate-x-1/2 -translate-y-1/2 flex-col items-center justify-center border-2 px-1 text-center leading-tight shadow-tier1 transition-[box-shadow,transform] ${
                s.shape === 'REDONDA' ? 'rounded-full' : 'rounded-2xl'
              } ${st.card} ${faded ? 'opacity-50' : ''} ${editing ? 'cursor-grab touch-none active:cursor-grabbing' : 'active:scale-95'} ${
                sel ? 'z-10 ring-4 ring-primary/40' : ''
              } ${moving === t.id ? 'z-20 scale-105 shadow-tier3' : ''} ${highlight?.has(t.id) ? 'ring-4 ring-primary' : ''}`}
            >
              <span className="max-w-full truncate text-base leading-none font-extrabold" title={t.name}>
                {shortName(t.name)}
              </span>
              {editing ? (
                <span className="flex items-center gap-0.5 text-[10px] text-muted">
                  <Icon name="chair" className="text-[12px]" /> {t.seats}
                </span>
              ) : t.accounts.length === 0 ? (
                <span className="flex items-center gap-0.5 text-[10px] text-muted">
                  <Icon name="chair" className="text-[12px]" /> {t.seats}
                </span>
              ) : (
                <>
                  <span className="num text-[11px] font-bold">{money(total)}</span>
                  <span className="text-[10px] text-muted">{minutes} min</span>
                </>
              )}
              {!editing && (ready > 0 || pending > 0 || t.state === 'EN_CAJA') && (
                <span className="absolute top-1/2 -right-2.5 flex -translate-y-1/2 flex-col gap-0.5 [&>span]:h-5 [&>span]:min-w-5">
                  {ready > 0 && (
                    <span className="flex h-6 min-w-6 items-center justify-center rounded-full bg-success px-1 text-[11px] font-bold text-white shadow-tier1" title="Platos listos">
                      <Icon name="room_service" className="text-[14px]" />
                      {ready}
                    </span>
                  )}
                  {pending > 0 && (
                    <span className="flex h-6 min-w-6 items-center justify-center rounded-full bg-warning px-1 text-[11px] font-bold text-white shadow-tier1" title="Sin enviar a cocina">
                      {pending}
                    </span>
                  )}
                  {t.state === 'EN_CAJA' && (
                    <span className="flex h-6 w-6 items-center justify-center rounded-full bg-wallet text-white shadow-tier1" title="Entregada a caja">
                      <Icon name="payments" className="text-[14px]" />
                    </span>
                  )}
                </span>
              )}
            </button>
          )
        })}
      </div>
    </div>
  )
}
