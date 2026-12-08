import { useCallback, useMemo, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { Banner, Button, EmptyState, Field, Icon, Modal, Spinner, Tabs, useToast } from '../../components/ui'
import { api, ApiError } from '../../lib/api'
import { useAuth } from '../../lib/auth'
import { fold } from '../../lib/search'
import { money, qty } from '../../lib/format'
import { playAlert, unlockSound } from '../../lib/kitchenAlerts'
import { TABLE_STATE, type DiningTableDto, type Floor, type HandoffItem, type TableOrder, type TableShape } from '../../lib/restaurantTypes'
import { METHOD_LABELS, type SaleDto } from '../../lib/posTypes'
import { FloorPlan, layoutSpots, type Spot } from './FloorPlan'
import { usePolling } from '../../lib/usePolling'

const hour = (iso: string) => new Date(iso).toLocaleTimeString('es-CO', { hour: 'numeric', minute: '2-digit' })
const VIEW_KEY = 'tp_floor_view'
const SHAPES: { value: TableShape; label: string; icon: string }[] = [
  { value: 'CUADRADA', label: 'Cuadrada', icon: 'crop_square' },
  { value: 'REDONDA', label: 'Redonda', icon: 'circle' },
  { value: 'LARGA', label: 'Larga', icon: 'rectangle' },
]

function savedView(): 'plano' | 'lista' {
  try {
    return localStorage.getItem(VIEW_KEY) === 'lista' ? 'lista' : 'plano'
  } catch {
    return 'plano'
  }
}

/**
 * Mesas del restaurante, en un plano que se parece al salón (o en lista). Cada mesa muestra su estado (libre, ocupada,
 * pidió la cuenta, entregada a caja o con platos listos), el total y el tiempo. Tocar una mesa libre la abre; una
 * ocupada abre su cuenta. Arriba quedan las mesas del mesero a un toque y un buscador "ir a la mesa". La caja ve aquí
 * las cuentas que los meseros le entregaron. Suena cuando la cocina termina un plato de tus mesas, cuando un cliente
 * pide desde el QR y cuando un mesero entrega una cuenta a la caja.
 */
export default function FloorPage() {
  const { can, has, me } = useAuth()
  const navigate = useNavigate()
  const toast = useToast()
  const cashier = can('POS_VENDER')
  const [floor, setFloor] = useState<Floor | null>(null)
  const [area, setArea] = useState<string>('todas')
  const [error, setError] = useState('')
  const [opening, setOpening] = useState<DiningTableDto | null>(null)
  const [choose, setChoose] = useState<DiningTableDto | null>(null)
  const [orders, setOrders] = useState<TableOrder[]>([])
  const [handoffs, setHandoffs] = useState<HandoffItem[]>([])
  const [review, setReview] = useState<TableOrder | null>(null)
  const [onlyMine, setOnlyMine] = useState(() => !cashier)
  const [view, setViewState] = useState(savedView)
  const [find, setFind] = useState('')
  // Organizar el plano: posiciones en borrador hasta guardar.
  const [draft, setDraft] = useState<Map<number, Spot> | null>(null)
  const [selected, setSelected] = useState<number | null>(null)
  const [saving, setSaving] = useState(false)
  /** Platos listos que ya se avisaron, por cuenta (para sonar solo cuando aumentan). */
  const readySeen = useRef<Map<number, number> | null>(null)
  const ordersSeen = useRef<Set<number> | null>(null)
  const handoffsSeen = useRef<Set<number> | null>(null)
  const editing = draft !== null

  const setView = (v: 'plano' | 'lista') => {
    setViewState(v)
    try {
      localStorage.setItem(VIEW_KEY, v)
    } catch {
      /* sin almacenamiento */
    }
  }

  const load = useCallback(() => {
    api<Floor>('/restaurant/floor')
      .then((f) => {
        setFloor(f)
        setError('')
        const before = readySeen.current
        const now = new Map<number, number>()
        const news: string[] = []
        for (const t of f.tables) {
          for (const a of t.accounts) {
            now.set(a.id, a.ready)
            if (before && a.mine && a.ready > (before.get(a.id) ?? 0)) news.push(t.name)
          }
        }
        readySeen.current = now
        if (news.length) {
          playAlert('ready')
          toast(`Platos listos para llevar: ${[...new Set(news)].join(', ')}`)
        }
      })
      .catch((e) => setError(e.message))
    if (has('TIENDA_ONLINE')) {
      api<TableOrder[]>('/restaurant/table-orders')
        .then((list) => {
          setOrders(list)
          const seen = ordersSeen.current
          if (seen && list.some((o) => !seen.has(o.id))) playAlert('order')
          ordersSeen.current = new Set(list.map((o) => o.id))
        })
        .catch(() => {})
    }
    if (cashier) {
      api<HandoffItem[]>('/restaurant/handoffs')
        .then((list) => {
          setHandoffs(list)
          const seen = handoffsSeen.current
          const fresh = seen ? list.filter((h) => !seen.has(h.accountId)) : []
          if (fresh.length) {
            playAlert('order')
            toast(`${fresh.map((h) => h.label).join(', ')}: el mesero entregó la cuenta a caja`)
          }
          handoffsSeen.current = new Set(list.map((h) => h.accountId))
        })
        .catch(() => {})
    }
  }, [has, toast, cashier])
  // La cocina va marcando platos listos; los meseros la miran sin tocarla, así que no se pausa por inactividad.
  usePolling(load, { every: 10_000, pauseWhenIdle: false })

  const goAccount = (id: number, charge = false) => navigate(`/pos?cuenta=${id}${charge ? '&cobrar=1' : ''}`)

  function tap(t: DiningTableDto) {
    if (t.accounts.length === 0) return setOpening(t)
    const mine = t.accounts.filter((a) => a.mine)
    if (!mine.length) return toast(`${t.name} la atiende ${t.accounts[0]!.waiterName}`, 'danger')
    if (mine.length === 1) return goAccount(mine[0]!.id, cashier && !!mine[0]!.handoff)
    setChoose(t)
  }

  const tables = floor?.tables ?? []
  const myTables = useMemo(() => tables.filter((t) => t.accounts.some((a) => a.mine && a.waiterName === me?.fullName)), [tables, me?.fullName])
  // "Ir a la mesa": por nombre o por número ("5" encuentra "Mesa 5", no "Mesa 15").
  const found = useMemo(() => {
    const q = fold(find.trim())
    if (!q) return []
    const exact = tables.filter((t) => fold(t.name) === q || fold(t.name).replace(/\D/g, '') === q)
    if (exact.length) return exact
    return tables.filter((t) => fold(t.name).includes(q))
  }, [find, tables])

  if (error) return <Banner>{error}</Banner>
  if (!floor) return <Spinner />
  const isOthers = (t: DiningTableDto) => t.accounts.length > 0 && !t.accounts.some((a) => a.mine)
  const isMine = (t: DiningTableDto) => t.accounts.length === 0 || t.accounts.some((a) => a.mine && a.waiterName === me?.fullName)
  const inArea = (t: DiningTableDto) => area === 'todas' || String(t.areaId ?? 'sin') === area
  const shown = floor.tables.filter((t) => inArea(t) && (editing || !onlyMine || isMine(t)))
  const counts = floor.tables.reduce((acc, t) => ((acc[t.state] = (acc[t.state] ?? 0) + 1), acc), {} as Record<string, number>)
  const highlight = new Set(found.map((t) => t.id))

  // Un plano por salón (las mesas sin salón van juntas al final).
  const sections = [
    ...floor.areas.map((a) => ({ key: String(a.id), name: a.name, tables: shown.filter((t) => t.areaId === a.id) })),
    { key: 'sin', name: floor.areas.length ? 'Sin salón' : '', tables: shown.filter((t) => t.areaId == null || !floor.areas.some((a) => a.id === t.areaId)) },
  ].filter((s) => s.tables.length > 0)
  // Las posiciones se calculan con TODAS las mesas del salón (no solo las filtradas), para que no se muevan al filtrar.
  const spotsFor = (key: string) => {
    const all = floor.tables.filter((t) => (key === 'sin' ? t.areaId == null || !floor.areas.some((a) => a.id === t.areaId) : String(t.areaId) === key))
    const auto = layoutSpots(all)
    if (draft) for (const [id, s] of draft) if (auto.has(id)) auto.set(id, s)
    return auto
  }

  function startEditing() {
    const m = new Map<number, Spot>()
    for (const s of sections) for (const [id, sp] of spotsFor(s.key)) m.set(id, sp)
    setDraft(m)
    setSelected(null)
    setView('plano')
  }
  async function saveLayout() {
    if (!draft) return
    setSaving(true)
    try {
      const f = await api<Floor>('/restaurant/layout', {
        method: 'PUT',
        body: { tables: [...draft].map(([id, s]) => ({ id, posX: Math.round(s.x * 100) / 100, posY: Math.round(s.y * 100) / 100, shape: s.shape })) },
      })
      setFloor(f)
      setDraft(null)
      setSelected(null)
      toast('Plano guardado: así lo verán todos')
    } catch (e) {
      toast(e instanceof ApiError ? e.message : 'No se pudo guardar el plano', 'danger')
    } finally {
      setSaving(false)
    }
  }
  const selTable = selected ? floor.tables.find((t) => t.id === selected) : null
  const selSpot = selected && draft ? draft.get(selected) : undefined

  return (
    <div className="space-y-4" onPointerDown={unlockSound}>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-bold tracking-tight">Mesas</h1>
          <p className="text-sm text-muted">
            {counts.LIBRE ?? 0} libres · {(counts.OCUPADA ?? 0) + (counts.LISTO ?? 0)} ocupadas · {(counts.POR_COBRAR ?? 0) + (counts.EN_CAJA ?? 0)} por cobrar
          </p>
        </div>
        {!editing && (
          <div className="flex flex-wrap gap-2">
            <Link to="/reservas" className="flex h-11 items-center gap-2 rounded-xl border border-line bg-card px-4 text-sm font-semibold">
              <Icon name="event_seat" className="text-[20px] text-primary" /> Reservas
            </Link>
            {(can('POS_VENDER') || can('COCINA_VER')) && (
              <Link to="/cocina" className="flex h-11 items-center gap-2 rounded-xl border border-line bg-card px-4 text-sm font-semibold">
                <Icon name="soup_kitchen" className="text-[20px] text-primary" /> Cocina
              </Link>
            )}
            {can('CONFIG_EDITAR') && floor.tables.length > 0 && (
              <button type="button" onClick={startEditing} className="flex h-11 items-center gap-2 rounded-xl border border-line bg-card px-4 text-sm font-semibold">
                <Icon name="drag_pan" className="text-[20px] text-primary" /> Organizar plano
              </button>
            )}
            {can('CONFIG_EDITAR') && (
              <Link to="/mesas/configurar" className="flex h-11 items-center gap-2 rounded-xl border border-line bg-card px-4 text-sm font-semibold">
                <Icon name="settings" className="text-[20px] text-muted" /> Configurar
              </Link>
            )}
          </div>
        )}
      </div>

      {/* Caja: cuentas que los meseros cobraron en la mesa y entregaron. */}
      {!editing && handoffs.length > 0 && (
        <section className="space-y-2 rounded-2xl border-2 border-wallet bg-wallet-soft p-3">
          <h2 className="flex items-center gap-2 text-sm font-bold text-wallet-ink">
            <Icon name="payments" className="text-[20px]" /> Entregadas a caja ({handoffs.length})
          </h2>
          <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
            {handoffs.map((h) => (
              <HandoffCard key={h.accountId} item={h} onCharge={() => goAccount(h.accountId, true)} />
            ))}
          </div>
        </section>
      )}

      {!editing && orders.length > 0 && (
        <section className="space-y-2 rounded-2xl border-2 border-primary bg-primary-tint p-3">
          <h2 className="flex items-center gap-2 text-sm font-bold text-primary-active">
            <Icon name="qr_code_2" className="text-[20px]" /> Pedidos desde la mesa ({orders.length})
          </h2>
          <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
            {orders.map((o) => (
              <button key={o.id} type="button" onClick={() => setReview(o)} className="rounded-xl bg-card p-3 text-left shadow-tier1 ring-1 ring-line">
                <div className="flex items-center justify-between text-sm">
                  <span className="font-bold">{o.tableLabel ?? 'Mesa'}</span>
                  <span className="text-xs text-muted">{hour(o.createdAt)}</span>
                </div>
                <div className="text-xs text-muted">
                  {o.customerName} · {o.lines.length} {o.lines.length === 1 ? 'producto' : 'productos'} · <b className="num text-ink">{money(o.total)}</b>
                </div>
                <div className="mt-1 text-xs font-bold text-primary">Revisar y pasar a la cuenta →</div>
              </button>
            ))}
          </div>
        </section>
      )}

      {/* Acceso rápido: mis mesas a un toque y "ir a la mesa". */}
      {!editing && floor.tables.length > 0 && (
        <div className="space-y-2">
          <div className="relative">
            <Icon name="search" className="pointer-events-none absolute top-1/2 left-3 -translate-y-1/2 text-[20px] text-muted" />
            <input
              value={find}
              onChange={(e) => setFind(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && found.length === 1) {
                  tap(found[0]!)
                  setFind('')
                }
                if (e.key === 'Escape') setFind('')
              }}
              inputMode="search"
              placeholder="Ir a la mesa… (escribe el número)"
              aria-label="Buscar una mesa"
              className="h-12 w-full rounded-xl border border-line bg-card pr-3 pl-10 text-base outline-none focus:border-primary focus:ring-2 focus:ring-primary/20"
            />
          </div>
          {find.trim() !== '' && (
            <div className="flex flex-wrap gap-2">
              {found.length === 0 ? (
                <span className="text-sm text-muted">No hay una mesa con ese nombre.</span>
              ) : (
                found.slice(0, 8).map((t) => (
                  <TableChip
                    key={t.id}
                    table={t}
                    onClick={() => {
                      tap(t)
                      setFind('')
                    }}
                  />
                ))
              )}
            </div>
          )}
          {find.trim() === '' && myTables.length > 0 && (
            <div className="flex items-center gap-2 overflow-x-auto pb-1">
              <span className="shrink-0 text-xs font-bold tracking-wide text-muted uppercase">Mis mesas</span>
              {myTables.map((t) => (
                <TableChip key={t.id} table={t} onClick={() => tap(t)} />
              ))}
            </div>
          )}
        </div>
      )}

      <div className="flex flex-wrap items-center gap-2">
        {floor.areas.length > 0 && (
          <div className="overflow-x-auto">
            <Tabs
              value={area}
              onChange={setArea}
              items={[{ value: 'todas', label: 'Todas' }, ...floor.areas.map((a) => ({ value: String(a.id), label: a.name }))]}
            />
          </div>
        )}
        {!editing && (
          <>
            <button
              type="button"
              onClick={() => setOnlyMine(!onlyMine)}
              className={`flex h-9 items-center gap-1.5 rounded-xl px-3 text-xs font-semibold ${onlyMine ? 'bg-primary text-white' : 'bg-line-soft text-muted'}`}
              aria-pressed={onlyMine}
            >
              <Icon name="person" className="text-[16px]" /> Mis mesas y libres
            </button>
            <div className="ml-auto flex rounded-xl bg-line-soft p-1" role="group" aria-label="Cómo ver las mesas">
              {(['plano', 'lista'] as const).map((v) => (
                <button
                  key={v}
                  type="button"
                  onClick={() => setView(v)}
                  aria-pressed={view === v}
                  className={`flex h-8 items-center gap-1 rounded-lg px-3 text-xs font-semibold ${view === v ? 'bg-card text-ink shadow-tier1' : 'text-muted'}`}
                >
                  <Icon name={v === 'plano' ? 'map' : 'grid_view'} className="text-[16px]" /> {v === 'plano' ? 'Plano' : 'Lista'}
                </button>
              ))}
            </div>
          </>
        )}
      </div>

      {editing ? (
        <div className="sticky top-2 z-20 space-y-2 rounded-2xl border border-primary/30 bg-card p-3 shadow-tier2">
          <div className="flex flex-wrap items-center gap-2">
            <p className="flex-1 text-sm">
              <b>Organiza tu salón:</b> arrastra cada mesa a su lugar. Toca una para cambiarle la forma.
            </p>
            <Button variant="secondary" onClick={() => (setDraft(null), setSelected(null))} disabled={saving}>
              Cancelar
            </Button>
            <Button icon="check" loading={saving} onClick={saveLayout}>
              Guardar plano
            </Button>
          </div>
          {selTable && selSpot && (
            <div className="flex flex-wrap items-center gap-2 border-t border-line-soft pt-2">
              <span className="text-sm font-bold">{selTable.name}</span>
              {SHAPES.map((s) => (
                <button
                  key={s.value}
                  type="button"
                  onClick={() => setDraft((d) => new Map(d).set(selTable.id, { ...selSpot, shape: s.value }))}
                  aria-pressed={selSpot.shape === s.value}
                  className={`flex h-9 items-center gap-1 rounded-xl px-3 text-xs font-semibold ${selSpot.shape === s.value ? 'bg-primary text-white' : 'bg-line-soft text-ink'}`}
                >
                  <Icon name={s.icon} className="text-[16px]" /> {s.label}
                </button>
              ))}
            </div>
          )}
        </div>
      ) : (
        <div className="flex flex-wrap gap-3 text-xs text-muted">
          {Object.entries(TABLE_STATE).map(([k, v]) => (
            <span key={k} className="flex items-center gap-1.5">
              <span className={`h-2.5 w-2.5 rounded-full ${v.dot}`} /> {v.label}
            </span>
          ))}
        </div>
      )}

      {floor.tables.length === 0 ? (
        <EmptyState
          icon="table_restaurant"
          title="Todavía no hay mesas"
          text="Crea tus mesas y salones para empezar a atender."
          action={can('CONFIG_EDITAR') ? <Button onClick={() => navigate('/mesas/configurar')}>Crear mesas</Button> : undefined}
        />
      ) : view === 'plano' || editing ? (
        <div className="space-y-4" data-guide="mesas-plano">
          {sections.map((s) => (
            <section key={s.key} className="space-y-1.5">
              {s.name && sections.length > 1 && <h2 className="text-xs font-bold tracking-wider text-muted uppercase">{s.name}</h2>}
              <FloorPlan
                tables={s.tables}
                spots={spotsFor(s.key)}
                editing={editing}
                selected={selected}
                highlight={highlight}
                onTap={tap}
                isOthers={isOthers}
                onSelect={setSelected}
                onMove={(id, sp) => setDraft((d) => new Map(d).set(id, sp))}
              />
            </section>
          ))}
          {!editing && <p className="text-xs text-muted sm:hidden">Desliza el plano a los lados para ver todo el salón.</p>}
        </div>
      ) : (
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-5" data-guide="mesas-plano">
          {shown.map((t) => (
            <TableCard key={t.id} table={t} reservation={floor.reservations?.[String(t.id)]} faded={isOthers(t)} onTap={() => tap(t)} highlight={highlight.has(t.id)} />
          ))}
        </div>
      )}

      {opening && (
        <OpenTableModal
          table={opening}
          reservedFor={floor.reservations?.[String(opening.id)]?.name}
          onClose={() => setOpening(null)}
          onOpened={(sale) => {
            setOpening(null)
            toast(`${opening.name} abierta`)
            goAccount(sale.id)
          }}
        />
      )}
      {choose && (
        <Modal open title={`${choose.name}: ¿qué cuenta?`} onClose={() => setChoose(null)}>
          <div className="space-y-2">
            {choose.accounts
              .filter((a) => a.mine)
              .map((a) => (
                <button
                  key={a.id}
                  type="button"
                  onClick={() => goAccount(a.id, cashier && !!a.handoff)}
                  className="flex w-full items-center justify-between rounded-xl border border-line p-3 text-left"
                >
                  <span className="font-semibold">
                    {a.label}
                    {a.handoff && <span className="ml-2 text-xs font-bold text-wallet-ink">· en caja</span>}
                  </span>
                  <span className="num font-bold">{money(a.total)}</span>
                </button>
              ))}
          </div>
        </Modal>
      )}
      {review && (
        <TableOrderModal
          order={review}
          onClose={() => setReview(null)}
          onDone={(msg) => {
            setReview(null)
            toast(msg)
            load()
          }}
        />
      )}
    </div>
  )
}

function TableChip({ table: t, onClick }: { table: DiningTableDto; onClick: () => void }) {
  const st = TABLE_STATE[t.state]
  const total = t.accounts.reduce((s, a) => s + Number(a.total), 0)
  const ready = t.accounts.reduce((s, a) => s + a.ready, 0)
  return (
    <button type="button" onClick={onClick} className={`flex h-11 shrink-0 items-center gap-2 rounded-xl border-2 px-3 text-sm font-bold shadow-tier1 ${st.card}`}>
      <span className={`h-2.5 w-2.5 rounded-full ${st.dot}`} />
      {t.name}
      {total > 0 && <span className="num text-xs font-semibold text-muted">{money(total)}</span>}
      {ready > 0 && (
        <span className="flex items-center rounded-full bg-success px-1.5 text-[11px] text-white">
          <Icon name="room_service" className="text-[13px]" />
          {ready}
        </span>
      )}
    </button>
  )
}

function TableCard({
  table: t,
  reservation: res,
  faded,
  highlight,
  onTap,
}: {
  table: DiningTableDto
  reservation?: Floor['reservations'][string]
  faded: boolean
  highlight: boolean
  onTap: () => void
}) {
  const st = TABLE_STATE[t.state]
  const total = t.accounts.reduce((s, a) => s + Number(a.total), 0)
  const minutes = Math.max(0, ...t.accounts.map((a) => a.minutes))
  const ready = t.accounts.reduce((s, a) => s + a.ready, 0)
  const pending = t.accounts.reduce((s, a) => s + a.pendingToSend, 0)
  const handed = t.accounts.find((a) => a.handoff)?.handoff
  return (
    <button
      type="button"
      onClick={onTap}
      className={`relative flex min-h-[112px] flex-col rounded-2xl border-2 p-3 text-left shadow-tier1 transition active:scale-[0.98] ${st.card} ${faded ? 'opacity-60' : ''} ${
        highlight ? 'ring-4 ring-primary' : ''
      }`}
    >
      <div className="flex items-center justify-between gap-2">
        <span className="text-base font-bold">{t.name}</span>
        <span className="flex items-center gap-1 text-[11px] text-muted">
          <Icon name="chair" className="text-[14px]" /> {t.seats}
        </span>
      </div>
      {t.accounts.length === 0 ? (
        <span className="mt-auto text-xs font-semibold text-muted">Libre · toca para abrir</span>
      ) : (
        <div className="mt-1 space-y-0.5 text-xs">
          <div className="num text-lg font-bold">{money(total)}</div>
          <div className="text-muted">
            {t.accounts[0]!.waiterName.split(' ')[0]} · {minutes} min{t.accounts.length > 1 ? ` · ${t.accounts.length} cuentas` : ''}
          </div>
          {ready > 0 && <div className="font-bold text-success-ink">● {ready} listo(s) para llevar</div>}
          {pending > 0 && <div className="font-semibold text-warning-ink">{pending} sin enviar a cocina</div>}
          {t.state === 'POR_COBRAR' && <div className="font-semibold text-warning-ink">Pidió la cuenta</div>}
          {handed && (
            <div className="font-semibold text-wallet-ink">
              En caja · {METHOD_LABELS[handed.method] ?? handed.method}
            </div>
          )}
        </div>
      )}
      {res && (
        <div className="mt-1.5 flex items-center gap-1 rounded-lg bg-wallet-soft px-1.5 py-0.5 text-[11px] font-semibold text-wallet-ink">
          <Icon name="event_seat" className="text-[14px]" />
          <span className="truncate">
            {hour(res.reservedAt)} · {res.name} ({res.people})
          </span>
        </div>
      )}
    </button>
  )
}

/** Cuenta entregada a caja: cómo pagó el cliente y, en efectivo, cuánto entregó y cuánto hay que devolver. */
function HandoffCard({ item: h, onCharge }: { item: HandoffItem; onCharge: () => void }) {
  const d = h.handoff
  const changed = Number(d.total) !== Number(h.total)
  const tipCash = d.tip && d.tipMethod === 'EFECTIVO' ? Number(d.tip) : 0
  const change = d.method === 'EFECTIVO' ? Number(d.received) - Number(h.total) - tipCash : 0
  return (
    <button type="button" onClick={onCharge} className="rounded-xl bg-card p-3 text-left shadow-tier1 ring-1 ring-line">
      <div className="flex items-center justify-between gap-2 text-sm">
        <span className="font-bold">{h.label}</span>
        <span className="num font-extrabold">{money(h.total)}</span>
      </div>
      <div className="text-xs text-muted">
        {d.by.split(' ')[0]} · {hour(d.at)} · {METHOD_LABELS[d.method] ?? d.method}
        {d.method === 'EFECTIVO' && <> · recibió {money(d.received)}</>}
        {d.tip ? <> · propina {money(d.tip)}</> : null}
      </div>
      {d.method === 'EFECTIVO' && change > 0 && <div className="text-xs font-semibold text-ink">Cambio a devolver: {money(change)}</div>}
      {d.note && <div className="text-xs text-muted">“{d.note}”</div>}
      {changed && <div className="mt-1 text-xs font-bold text-warning-ink">Ojo: la cuenta cambió después de entregarla ({money(d.total)} → {money(h.total)})</div>}
      <div className="mt-1 text-xs font-bold text-wallet-ink">Confirmar el cobro →</div>
    </button>
  )
}

function OpenTableModal({
  table,
  reservedFor,
  onClose,
  onOpened,
}: {
  table: DiningTableDto
  reservedFor?: string
  onClose: () => void
  onOpened: (s: SaleDto) => void
}) {
  const [guests, setGuests] = useState('')
  const [busy, setBusy] = useState<number | null>(null)
  const [error, setError] = useState('')
  async function open(n: number) {
    setBusy(n)
    setError('')
    try {
      onOpened(await api<SaleDto>(`/restaurant/tables/${table.id}/open`, { body: { guests: n || undefined } }))
    } catch (e) {
      setError(e instanceof ApiError ? e.message : 'No se pudo abrir la mesa')
    } finally {
      setBusy(null)
    }
  }
  const quick = Array.from({ length: Math.max(4, Math.min(8, table.seats)) }, (_, i) => i + 1)
  return (
    <Modal open title={`Abrir ${table.name}`} onClose={onClose}>
      <div className="space-y-3">
        {error && <Banner>{error}</Banner>}
        {reservedFor && (
          <Banner tone="warning">
            Esta mesa está reservada para {reservedFor}. Si son ellos, ábrela desde <Link to="/reservas" className="underline">Reservas</Link> con “Llegaron”.
          </Banner>
        )}
        <p className="text-sm font-semibold">¿Cuántas personas? Toca y se abre la mesa.</p>
        <div className="grid grid-cols-4 gap-2">
          {quick.map((n) => (
            <button
              key={n}
              type="button"
              disabled={busy !== null}
              onClick={() => open(n)}
              className="num flex h-14 items-center justify-center rounded-xl border-2 border-line bg-card text-xl font-extrabold hover:border-primary hover:bg-primary-tint disabled:opacity-50"
            >
              {busy === n ? <Spinner /> : n}
            </button>
          ))}
        </div>
        <div className="flex items-end gap-2">
          <div className="flex-1">
            <Field label="Otro número" inputMode="numeric" value={guests} onChange={(e) => setGuests(e.target.value.replace(/\D/g, ''))} />
          </div>
          <Button variant="secondary" disabled={!Number(guests) || busy !== null} onClick={() => open(Number(guests))}>
            Abrir
          </Button>
        </div>
        <button type="button" disabled={busy !== null} onClick={() => open(0)} className="w-full text-center text-sm font-semibold text-primary">
          Abrir sin contar personas
        </button>
        <p className="text-xs text-muted">La cuenta queda a tu nombre como mesero.</p>
      </div>
    </Modal>
  )
}

/** Pedido que el cliente hizo desde el QR de su mesa: el mesero lo revisa y lo pasa a la cuenta (va directo a cocina). */
function TableOrderModal({ order, onClose, onDone }: { order: TableOrder; onClose: () => void; onDone: (msg: string) => void }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [rejecting, setRejecting] = useState(false)
  const [reason, setReason] = useState('')

  async function accept() {
    setBusy(true)
    setError('')
    try {
      await api(`/restaurant/table-orders/${order.id}/accept`, { body: {} })
      onDone(`Pedido pasado a ${order.tableLabel} y enviado a la cocina`)
    } catch (e) {
      setError(e instanceof ApiError ? e.message : 'No se pudo pasar el pedido')
    } finally {
      setBusy(false)
    }
  }
  async function reject() {
    if (!reason.trim()) return setError('Escribe el motivo')
    setBusy(true)
    setError('')
    try {
      await api(`/restaurant/table-orders/${order.id}/reject`, { body: { reason: reason.trim() } })
      onDone('Pedido descartado')
    } catch (e) {
      setError(e instanceof ApiError ? e.fields.reason ?? e.message : 'No se pudo descartar')
    } finally {
      setBusy(false)
    }
  }

  return (
    <Modal
      open
      title={`${order.tableLabel ?? 'Mesa'} · pedido de ${order.customerName}`}
      onClose={onClose}
      footer={
        rejecting ? (
          <div className="flex w-full gap-2">
            <Button variant="secondary" onClick={() => setRejecting(false)}>
              Volver
            </Button>
            <Button variant="danger" className="flex-1" loading={busy} onClick={reject}>
              Descartar pedido
            </Button>
          </div>
        ) : (
          <div className="flex w-full gap-2">
            <Button variant="secondary" icon="close" onClick={() => setRejecting(true)}>
              Descartar
            </Button>
            <Button className="flex-1" icon="soup_kitchen" loading={busy} onClick={accept}>
              Pasar a la cuenta y a cocina
            </Button>
          </div>
        )
      }
    >
      <div className="space-y-3">
        {error && <Banner>{error}</Banner>}
        <ul className="divide-y divide-line-soft rounded-xl border border-line">
          {order.lines.map((l) => (
            <li key={l.id} className="px-3 py-2 text-sm">
              <div className="flex justify-between gap-2">
                <span className="font-semibold">
                  {qty(Number(l.quantity))} × {l.productName}
                </span>
                <span className="num">{money(l.lineTotal)}</span>
              </div>
              {l.modifiers && <div className="text-xs text-muted">{l.modifiers}</div>}
              {l.note && <div className="text-xs font-semibold text-warning-ink">“{l.note}”</div>}
            </li>
          ))}
        </ul>
        {order.notes && <p className="text-sm text-muted">Nota: {order.notes}</p>}
        <div className="flex justify-between text-sm font-bold">
          <span>Total</span>
          <span className="num">{money(order.total)}</span>
        </div>
        {rejecting && <Field label="¿Por qué se descarta?" value={reason} onChange={(e) => setReason(e.target.value)} placeholder="Ya lo pidieron al mesero, pedido repetido…" />}
        <p className="text-xs text-muted">Al pasarlo, los precios son los de la carta del salón y la comanda sale de una vez a la cocina.</p>
      </div>
    </Modal>
  )
}
