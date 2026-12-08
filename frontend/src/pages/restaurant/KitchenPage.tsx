import { useCallback, useEffect, useRef, useState } from 'react'
import { Banner, Button, Chip, EmptyState, Icon, Modal, Spinner, Tabs, Toggle, useToast } from '../../components/ui'
import { api, ApiError } from '../../lib/api'
import { qty } from '../../lib/format'
import { playAlert, setSoundEnabled, soundEnabled, soundUnlocked, unlockSound } from '../../lib/kitchenAlerts'
import { autoPrintEnabled, groupComandas, printComandas, printWidth, setAutoPrint, setPrintWidth } from '../../lib/kitchenPrint'
import type { KitchenTicketDto } from '../../lib/restaurantTypes'
import { useDragDrop } from '../../lib/dragDrop'
import { usePolling } from '../../lib/usePolling'

type StationTab = 'COCINA' | 'BAR' | 'TODAS'
type Column = { status: KitchenTicketDto['status']; title: string; next: KitchenTicketDto['status']; action: string; tone: string }
const DROP_BAR: { status: KitchenTicketDto['status']; label: string; icon: string }[] = [
  { status: 'PENDIENTE', label: 'Pendiente', icon: 'hourglass_top' },
  { status: 'PREPARANDO', label: 'Preparando', icon: 'skillet' },
  { status: 'LISTO', label: 'Listo', icon: 'room_service' },
  { status: 'ENTREGADO', label: 'Entregado', icon: 'done_all' },
]

/** Una comanda en una columna: los platos de la misma mesa, número de comanda y estación que van juntos. */
interface ComandaGroup {
  key: string
  status: KitchenTicketDto['status']
  cancel: boolean
  items: KitchenTicketDto[]
}

function groupTickets(list: KitchenTicketDto[]): ComandaGroup[] {
  const map = new Map<string, ComandaGroup>()
  for (const t of list) {
    const key = `${t.status}|${t.comanda}|${t.station}|${t.saleId ?? `o${t.onlineOrderId}`}|${t.kind}`
    const g = map.get(key) ?? { key, status: t.status, cancel: t.kind === 'ANULAR', items: [] }
    g.items.push(t)
    map.set(key, g)
  }
  return [...map.values()]
}

const COLUMNS: Column[] = [
  { status: 'PENDIENTE', title: 'Pendientes', next: 'PREPARANDO', action: 'Empezar', tone: 'border-warning' },
  { status: 'PREPARANDO', title: 'Preparando', next: 'LISTO', action: 'Listo', tone: 'border-primary' },
  { status: 'LISTO', title: 'Listos para llevar', next: 'ENTREGADO', action: 'Entregado', tone: 'border-success' },
]

/**
 * Pantalla de cocina (o de bar): las comandas llegan solas con un aviso sonoro y, si se quiere, se imprimen solas en la
 * impresora de la cocina. Se tocan para pasar de pendiente a preparando y a listo; lo listo le suena al mesero en el
 * plano de mesas. Los domicilios y pedidos para llevar de la tienda en línea también llegan aquí.
 */
export default function KitchenPage() {
  const toast = useToast()
  const [station, setStation] = useState<StationTab>(() => (localStorage.getItem('tp_kitchen_station') as StationTab) || 'COCINA')
  const [tickets, setTickets] = useState<KitchenTicketDto[] | null>(null)
  const [error, setError] = useState('')
  const [sound, setSound] = useState(soundEnabled)
  const [audioReady, setAudioReady] = useState(soundUnlocked)
  const [autoPrint, setAuto] = useState(autoPrintEnabled)
  const [width, setWidth] = useState(printWidth)
  const [settings, setSettings] = useState(false)
  /** Comandas ya vistas en esta pantalla: lo nuevo suena y se imprime una sola vez. */
  const seen = useRef<Set<number> | null>(null)

  const load = useCallback(() => {
    api<KitchenTicketDto[]>(`/restaurant/kitchen${station === 'TODAS' ? '' : `?station=${station}`}`)
      .then((t) => {
        setTickets(t)
        setError('')
        const fresh = t.filter((x) => x.status === 'PENDIENTE' && !seen.current?.has(x.id))
        if (seen.current === null) {
          // Primera carga: lo que ya estaba no suena ni se imprime otra vez.
          seen.current = new Set(t.map((x) => x.id))
          return
        }
        t.forEach((x) => seen.current!.add(x.id))
        if (!fresh.length) return
        playAlert('new')
        if (autoPrintEnabled()) printComandas(groupComandas(fresh))
      })
      .catch((e) => setError(e.message))
  }, [station])
  useEffect(() => {
    seen.current = null
  }, [load])
  // Pantalla de pared: nadie la toca, así que no se pausa por inactividad; solo con la pestaña oculta.
  usePolling(load, { every: 8000, pauseWhenIdle: false })

  /** Cambia de columna uno o varios platos. Se mueven en pantalla de una vez y, si el servidor falla, se recarga. */
  async function moveMany(items: KitchenTicketDto[], status: KitchenTicketDto['status']) {
    unlockSound()
    setAudioReady(soundUnlocked())
    const ids = new Set(items.map((t) => t.id))
    setTickets((list) => (list ?? []).flatMap((t) => (!ids.has(t.id) ? [t] : status === 'ENTREGADO' ? [] : [{ ...t, status }])))
    try {
      await api(`/restaurant/kitchen/status`, { body: { ids: [...ids], status } })
      if (status === 'ENTREGADO') toast(`${items[0]!.tableLabel}: comanda entregada`)
    } catch (e) {
      toast(e instanceof ApiError ? e.message : 'No se pudo cambiar', 'danger')
    } finally {
      load()
    }
  }

  const { drag, start } = useDragDrop<ComandaGroup>((g, target) => {
    if (target === g.status) return
    void moveMany(g.items, target as KitchenTicketDto['status'])
  })

  if (error) return <Banner>{error}</Banner>
  if (!tickets) return <Spinner />

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-2xl font-bold tracking-tight">Pantalla de cocina</h1>
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() => {
              const on = !sound
              setSound(on)
              setSoundEnabled(on)
              setAudioReady(soundUnlocked())
              if (on) setTimeout(() => playAlert('new'), 50)
            }}
            className={`flex h-10 items-center gap-1.5 rounded-xl px-3 text-sm font-semibold ${sound ? 'bg-primary-tint text-primary-active' : 'bg-line-soft text-muted'}`}
            aria-pressed={sound}
          >
            <Icon name={sound ? 'volume_up' : 'volume_off'} className="text-[20px]" /> {sound ? 'Sonido' : 'Sin sonido'}
          </button>
          <button
            type="button"
            onClick={() => setSettings(true)}
            className={`flex h-10 items-center gap-1.5 rounded-xl px-3 text-sm font-semibold ${autoPrint ? 'bg-primary-tint text-primary-active' : 'bg-line-soft text-muted'}`}
          >
            <Icon name="print" className="text-[20px]" /> {autoPrint ? `Imprime solo (${width} mm)` : 'Impresora'}
          </button>
          <div className="w-64">
            <Tabs
              value={station}
              onChange={(v) => (setStation(v), localStorage.setItem('tp_kitchen_station', v))}
              items={[
                { value: 'COCINA', label: 'Cocina' },
                { value: 'BAR', label: 'Bar' },
                { value: 'TODAS', label: 'Todas' },
              ]}
            />
          </div>
        </div>
      </div>

      {sound && !audioReady && (
        <button
          type="button"
          onClick={() => {
            unlockSound()
            setTimeout(() => (setAudioReady(soundUnlocked()), playAlert('new')), 80)
          }}
          className="flex w-full items-center justify-center gap-2 rounded-2xl border border-warning/40 bg-warning-soft px-4 py-3 text-sm font-semibold text-warning-ink"
        >
          <Icon name="touch_app" /> Toca aquí una vez para que suenen las comandas nuevas
        </button>
      )}

      <p className="flex items-center gap-1.5 text-xs text-muted">
        <Icon name="drag_pan" className="text-[16px]" /> Arrastra una comanda a otra columna (con el dedo: mantenla presionada un momento). Toca un plato para pasar solo ese.
      </p>

      <div className="grid gap-4 lg:grid-cols-3">
        {COLUMNS.map((col) => {
          const groups = groupTickets(tickets.filter((t) => t.status === col.status))
          const count = groups.reduce((s, g) => s + g.items.length, 0)
          const hot = drag && drag.over === col.status && drag.item.status !== col.status
          return (
            <section
              key={col.status}
              data-drop={col.status}
              className={`min-h-[180px] space-y-2 rounded-2xl p-1.5 transition-colors ${hot ? 'bg-primary-tint ring-2 ring-primary' : drag ? 'ring-1 ring-line ring-dashed' : ''}`}
              data-guide={`cocina-${col.status.toLowerCase()}`}
            >
              <h2 className="flex items-center justify-between px-1 text-xs font-bold tracking-wider text-muted uppercase">
                {col.title}
                <span className="num rounded-full bg-line-soft px-2 py-0.5 text-ink">
                  {groups.length} {groups.length === 1 ? 'comanda' : 'comandas'} · {count}
                </span>
              </h2>
              {groups.length === 0 ? (
                <div className="rounded-2xl border border-dashed border-line p-6">
                  <EmptyState icon="done_all" title={drag ? 'Suelta aquí' : 'Nada aquí'} />
                </div>
              ) : (
                groups.map((g) => (
                  <ComandaCard
                    key={g.key}
                    group={g}
                    col={col}
                    showStation={station === 'TODAS'}
                    dragging={drag?.item.key === g.key}
                    onPointerDown={(e) => start(e, g)}
                    onAdvanceAll={() => moveMany(g.items, g.cancel ? 'ENTREGADO' : col.next)}
                    onAdvanceOne={(t) => moveMany([t], g.cancel ? 'ENTREGADO' : col.next)}
                    onPrint={() => printComandas([g.items])}
                  />
                ))
              )}
            </section>
          )
        })}
      </div>

      {/* Mientras se arrastra: barra fija abajo con todos los destinos (en el celular las columnas quedan una debajo de otra). */}
      {drag && (
        <div className="fixed inset-x-0 bottom-0 z-50 grid grid-cols-4 gap-2 border-t border-line bg-card/95 p-2 pb-[max(0.5rem,env(safe-area-inset-bottom))] shadow-tier3 backdrop-blur">
          {DROP_BAR.map((d) => (
            <div
              key={d.status}
              data-drop={d.status}
              className={`flex h-16 flex-col items-center justify-center rounded-xl border-2 text-xs font-bold transition ${
                drag.over === d.status ? 'scale-105 border-primary bg-primary text-white' : drag.item.status === d.status ? 'border-line text-muted opacity-50' : 'border-dashed border-line text-ink'
              }`}
            >
              <Icon name={d.icon} className="text-[22px]" />
              {d.label}
            </div>
          ))}
        </div>
      )}
      {drag && (
        <div
          className="pointer-events-none fixed z-[60] rotate-2 opacity-95 shadow-tier3"
          style={{ left: drag.x - drag.offsetX, top: drag.y - drag.offsetY, width: drag.width }}
        >
          <ComandaBody group={drag.item} showStation={station === 'TODAS'} />
        </div>
      )}

      {settings && (
        <Modal open title="Impresora de la cocina" onClose={() => setSettings(false)}>
          <div className="space-y-4 text-sm">
            <Toggle
              checked={autoPrint}
              onChange={(v) => (setAuto(v), setAutoPrint(v))}
              label="Imprimir solas las comandas nuevas"
              hint="Cada comanda que llegue a esta pantalla sale por la impresora de este equipo."
            />
            <div>
              <div className="mb-1.5 font-semibold">Ancho del papel</div>
              <Tabs
                value={String(width) as '58' | '80'}
                onChange={(v) => {
                  const w = v === '58' ? 58 : 80
                  setWidth(w)
                  setPrintWidth(w)
                }}
                items={[
                  { value: '80', label: '80 mm' },
                  { value: '58', label: '58 mm' },
                ]}
              />
            </div>
            <div className="rounded-xl bg-canvas p-3 text-xs text-muted">
              <p className="font-semibold text-ink">Para que imprima sin preguntar</p>
              <ol className="mt-1 list-decimal space-y-1 pl-4">
                <li>Pon la impresora de la cocina como predeterminada en este computador.</li>
                <li>
                  Abre Chrome o Edge con la opción <code className="rounded bg-card px-1">--kiosk-printing</code> (clic derecho en el acceso directo → Propiedades → al final de
                  “Destino”).
                </li>
                <li>Deja esta pantalla abierta. Cada equipo recuerda su propia configuración.</li>
              </ol>
            </div>
            <Button
              variant="secondary"
              icon="print"
              className="w-full"
              onClick={() =>
                printComandas([
                  [
                    {
                      id: 0,
                      saleId: null,
                      comanda: 0,
                      station: station === 'BAR' ? 'BAR' : 'COCINA',
                      tableLabel: 'Prueba',
                      waiterName: 'Impresora',
                      productName: 'Hoja de prueba',
                      quantity: 1,
                      modifiers: 'Si ves esto, la impresora quedó lista',
                      note: null,
                      kind: 'PEDIDO',
                      status: 'PENDIENTE',
                      createdAt: new Date().toISOString(),
                      startedAt: null,
                      readyAt: null,
                      deliveredAt: null,
                      minutes: 0,
                      onlineOrderId: null,
                    },
                  ],
                ])
              }
            >
              Imprimir una hoja de prueba
            </Button>
          </div>
        </Modal>
      )}
    </div>
  )
}

const latest = (g: ComandaGroup) => Math.max(...g.items.map((t) => t.minutes))

/** Contenido de la tarjeta de una comanda (también se usa en la copia que sigue al dedo al arrastrar). */
function ComandaBody({ group: g, showStation, onAdvanceOne }: { group: ComandaGroup; showStation: boolean; onAdvanceOne?: (t: KitchenTicketDto) => void }) {
  const first = g.items[0]!
  const minutes = latest(g)
  const late = g.status !== 'LISTO' && minutes >= 15
  const tone = g.cancel ? 'border-danger' : COLUMNS.find((c) => c.status === g.status)?.tone ?? 'border-line'
  return (
    <div className={`rounded-2xl border-l-4 bg-card p-3 ring-1 ring-line ${tone}`}>
      <div className="flex items-center justify-between gap-2 pr-10 text-sm">
        <span className="min-w-0 truncate font-bold">
          {first.onlineOrderId && <Icon name="delivery_dining" className="mr-0.5 align-[-3px] text-[16px] text-primary" />}
          {first.tableLabel} · comanda {first.comanda}
        </span>
        <span className={`num shrink-0 text-xs font-semibold ${late ? 'text-danger-ink' : 'text-muted'}`}>
          <Icon name="schedule" className="mr-0.5 align-[-3px] text-[14px]" />
          {minutes} min
        </span>
      </div>
      {g.cancel && (
        <div className="mt-1">
          <Chip tone="danger">{first.onlineOrderId ? 'ANULAR: se canceló el pedido' : 'ANULAR: el mesero lo quitó'}</Chip>
        </div>
      )}
      <ul className="mt-1.5 divide-y divide-line-soft">
        {g.items.map((t) => (
          <li key={t.id}>
            <button
              type="button"
              data-nodrag={onAdvanceOne ? '' : undefined}
              disabled={!onAdvanceOne}
              onClick={() => onAdvanceOne?.(t)}
              className="flex w-full items-start gap-2 rounded-lg py-1.5 text-left enabled:hover:bg-line-soft/60"
              title={onAdvanceOne ? 'Pasar solo este plato' : undefined}
            >
              <span className="num min-w-[2.2rem] rounded-md bg-line-soft px-1.5 text-center text-base font-extrabold">{qty(Number(t.quantity))}</span>
              <span className="min-w-0 flex-1">
                <span className={`block text-base leading-tight font-bold ${g.cancel ? 'text-danger-ink line-through' : ''}`}>{t.productName}</span>
                {t.modifiers && <span className="block text-sm text-ink">{t.modifiers}</span>}
                {t.note && <span className="mt-0.5 block rounded-md bg-warning-soft px-1.5 py-0.5 text-sm font-semibold text-warning-ink">“{t.note}”</span>}
              </span>
            </button>
          </li>
        ))}
      </ul>
      <div className="mt-1 flex h-8 items-center gap-2 pr-32 text-xs text-muted">
        <span className="truncate">{first.waiterName ?? ''}</span>
        {showStation && <Chip>{first.station === 'BAR' ? 'Bar' : 'Cocina'}</Chip>}
      </div>
    </div>
  )
}

function ComandaCard({
  group,
  col,
  showStation,
  dragging,
  onPointerDown,
  onAdvanceAll,
  onAdvanceOne,
  onPrint,
}: {
  group: ComandaGroup
  col: Column
  showStation: boolean
  dragging: boolean
  onPointerDown: (e: React.PointerEvent<HTMLElement>) => void
  onAdvanceAll: () => void
  onAdvanceOne: (t: KitchenTicketDto) => void
  onPrint: () => void
}) {
  const label = group.cancel ? 'Entendido' : group.items.length > 1 ? `Todo ${col.action.toLowerCase()}` : col.action
  return (
    <div
      onPointerDown={onPointerDown}
      onContextMenu={(e) => e.preventDefault()}
      className={`relative cursor-grab touch-pan-y shadow-tier1 select-none active:cursor-grabbing ${dragging ? 'opacity-30' : ''} rounded-2xl`}
    >
      <ComandaBody group={group} showStation={showStation} onAdvanceOne={group.items.length > 1 ? onAdvanceOne : undefined} />
      <button
        type="button"
        data-nodrag
        onClick={onPrint}
        aria-label={`Imprimir la comanda ${group.items[0]!.comanda}`}
        title="Imprimir la comanda"
        className="absolute top-1.5 right-1.5 flex h-9 w-9 items-center justify-center rounded-xl text-muted hover:bg-line-soft hover:text-ink"
      >
        <Icon name="print" className="text-[20px]" />
      </button>
      <button
        type="button"
        data-nodrag
        onClick={onAdvanceAll}
        className="absolute right-2 bottom-2 flex h-9 items-center gap-1 rounded-xl bg-primary-tint px-3 text-xs font-bold text-primary-active hover:bg-primary-soft"
      >
        {label} <Icon name="arrow_forward" className="text-[16px]" />
      </button>
    </div>
  )
}
