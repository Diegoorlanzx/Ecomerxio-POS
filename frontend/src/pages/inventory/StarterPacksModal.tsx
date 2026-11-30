import { useEffect, useMemo, useState } from 'react'
import { Banner, Button, Icon, Modal, Spinner } from '../../components/ui'
import { ApiError, http } from '../../lib/http'
import { money, parsePesos } from '../../lib/format'
import { ATTRIBUTION, categoryLabel } from '../../lib/masterCatalog'
import { UNIT_LABELS } from '../../lib/posTypes'

interface PackItem {
  masterId: number
  code?: string | null
  name: string
  unit: string
  category?: string | null
  inStore: boolean
}

interface Pack {
  code: string
  name: string
  description: string
  suggested: boolean
  items: PackItem[]
}

interface ApplyResult {
  created: number
  inactive: number
  skipped: number
  errors: string[]
}

const ICONS: Record<string, string> = {
  FRUTAS: 'nutrition',
  VERDURAS: 'eco',
  CARNES: 'set_meal',
  SUELTOS: 'egg',
  CIGARRILLOS: 'smoking_rooms',
  LICORES: 'liquor',
}

/**
 * Fase 3: agregar de un clic lo que no trae código de barras (frutas, verduras, carnes, sueltos) y los licores.
 * Paso 1: marcar paquetes y productos. Paso 2: tabla rápida de precios (Tab pasa al siguiente). Sin precio = se crea
 * inactivo para que nunca se venda en $0; se activa al ponerle precio en Inventario.
 */
export function StarterPacksModal({ onClose, onDone }: { onClose: () => void; onDone: (r: ApplyResult) => void }) {
  const [packs, setPacks] = useState<Pack[] | null>(null)
  const [chosen, setChosen] = useState<Set<number>>(new Set())
  const [open, setOpen] = useState<string | null>(null)
  const [step, setStep] = useState<1 | 2>(1)
  const [prices, setPrices] = useState<Record<number, string>>({})
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)

  useEffect(() => {
    http<Pack[]>('/master-catalog/packs')
      .then((p) => {
        setPacks(p)
        // Los sugeridos para el tipo de negocio vienen marcados (menos lo que la tienda ya tiene).
        setChosen(new Set(p.filter((x) => x.suggested).flatMap((x) => x.items.filter((i) => !i.inStore).map((i) => i.masterId))))
      })
      .catch((e) => setError(e instanceof ApiError && e.status === 0 ? 'Sin internet: los productos comunes necesitan conexión.' : 'No se pudo cargar la lista'))
  }, [])

  const all = useMemo(() => packs?.flatMap((p) => p.items) ?? [], [packs])
  const selected = all.filter((i) => chosen.has(i.masterId))
  const withPrice = selected.filter((i) => (parsePesos(prices[i.masterId] ?? '') ?? 0) > 0).length

  function togglePack(p: Pack, on: boolean) {
    setChosen((s) => {
      const n = new Set(s)
      for (const i of p.items) if (!i.inStore) (on ? n.add(i.masterId) : n.delete(i.masterId))
      return n
    })
  }

  function toggleItem(id: number) {
    setChosen((s) => {
      const n = new Set(s)
      if (n.has(id)) n.delete(id)
      else n.add(id)
      return n
    })
  }

  async function apply() {
    setSaving(true)
    setError('')
    try {
      const r = await http<ApplyResult>('/master-catalog/packs/apply', {
        body: { items: selected.map((i) => ({ masterId: i.masterId, price: parsePesos(prices[i.masterId] ?? '') ?? undefined })) },
      })
      onDone(r)
    } catch (e) {
      setError(e instanceof ApiError ? (e.status === 0 ? 'Sin internet: inténtalo cuando vuelva la conexión.' : e.message) : 'No se pudieron agregar')
    } finally {
      setSaving(false)
    }
  }

  return (
    <Modal
      open
      wide
      onClose={onClose}
      title={step === 1 ? 'Agregar productos comunes' : 'Ponles precio'}
      footer={
        step === 1 ? (
          <>
            <Button variant="secondary" className="flex-1 sm:flex-none" onClick={onClose}>
              Cancelar
            </Button>
            <div className="hidden flex-1 sm:block" />
            <Button className="flex-1 sm:flex-none" icon="arrow_forward" disabled={selected.length === 0} onClick={() => setStep(2)}>
              Siguiente ({selected.length})
            </Button>
          </>
        ) : (
          <>
            <Button variant="secondary" className="flex-1 sm:flex-none" onClick={() => setStep(1)}>
              Atrás
            </Button>
            <div className="hidden flex-1 sm:block" />
            <Button className="flex-1 sm:flex-none" icon="check" loading={saving} onClick={apply}>
              Agregar {selected.length}
            </Button>
          </>
        )
      }
    >
      {error && <Banner>{error}</Banner>}
      {!packs && !error && <Spinner />}
      {packs && step === 1 && (
        <div className="space-y-3">
          <p className="text-sm text-muted">
            Frutas, verduras, carnes y sueltos no traen código de barras: se crean con un <b>código corto</b> para buscarlos en la caja o
            programarlos en la báscula. Marcamos los que suelen servir para tu tipo de negocio.
          </p>
          {packs.map((p) => {
            const free = p.items.filter((i) => !i.inStore)
            const on = free.filter((i) => chosen.has(i.masterId)).length
            return (
              <div key={p.code} className="rounded-2xl border border-line">
                <div className="flex items-center gap-3 p-3">
                  <input
                    type="checkbox"
                    aria-label={`Agregar ${p.name}`}
                    className="size-5 shrink-0 accent-[var(--color-primary)]"
                    checked={free.length > 0 && on === free.length}
                    ref={(el) => {
                      if (el) el.indeterminate = on > 0 && on < free.length
                    }}
                    disabled={free.length === 0}
                    onChange={(e) => togglePack(p, e.target.checked)}
                  />
                  <Icon name={ICONS[p.code] ?? 'inventory_2'} className="text-[22px] text-primary" />
                  <button type="button" className="min-w-0 flex-1 text-left" onClick={() => setOpen(open === p.code ? null : p.code)}>
                    <span className="block font-semibold text-ink">
                      {p.name} <span className="num text-xs font-normal text-muted">({on} de {p.items.length})</span>
                    </span>
                    <span className="block text-xs text-muted">{p.description}</span>
                  </button>
                  <button type="button" aria-label="Ver productos" className="text-muted" onClick={() => setOpen(open === p.code ? null : p.code)}>
                    <Icon name={open === p.code ? 'expand_less' : 'expand_more'} />
                  </button>
                </div>
                {open === p.code && (
                  <ul className="grid gap-1 border-t border-line-soft p-3 sm:grid-cols-2">
                    {p.items.map((i) => (
                      <li key={i.masterId}>
                        <label className={`flex items-center gap-2 rounded-lg px-2 py-1.5 text-sm ${i.inStore ? 'opacity-60' : 'cursor-pointer hover:bg-line-soft'}`}>
                          <input
                            type="checkbox"
                            className="size-4 accent-[var(--color-primary)]"
                            checked={chosen.has(i.masterId)}
                            disabled={i.inStore}
                            onChange={() => toggleItem(i.masterId)}
                          />
                          <span className="min-w-0 flex-1 truncate">{i.name}</span>
                          {i.inStore ? (
                            <span className="text-[10px] font-semibold text-muted">Ya lo tienes</span>
                          ) : (
                            <span className="num text-[10px] text-muted">{i.code ?? 'por escanear'}</span>
                          )}
                        </label>
                      </li>
                    ))}
                  </ul>
                )}
              </div>
            )
          })}
          <p className="text-[10px] text-slate-400">{ATTRIBUTION}</p>
        </div>
      )}
      {packs && step === 2 && (
        <div className="space-y-3">
          <Banner tone="primary">
            Escribe el precio de venta de cada uno (Tab pasa al siguiente). Los que dejes vacíos se crean <b>inactivos</b> para que no se vendan
            en $0: les pones precio después en Inventario → Descontinuados.
          </Banner>
          <p className="num text-xs text-muted">
            {withPrice} de {selected.length} con precio
          </p>
          <div className="divide-y divide-line-soft rounded-2xl border border-line">
            {selected.map((i) => {
              const v = parsePesos(prices[i.masterId] ?? '')
              return (
                <div key={i.masterId} className="flex items-center gap-3 px-3 py-2">
                  <div className="min-w-0 flex-1">
                    <p className="truncate text-sm font-semibold text-ink">{i.name}</p>
                    <p className="text-[11px] text-muted">
                      {categoryLabel(i.category)} · por {(UNIT_LABELS[i.unit] ?? 'unidad').toLowerCase()}
                      {i.code ? <span className="num"> · código {i.code}</span> : ' · código por escanear'}
                    </p>
                  </div>
                  <div className="w-32 shrink-0">
                    <input
                      aria-label={`Precio de ${i.name}`}
                      inputMode="numeric"
                      placeholder="$ precio"
                      value={prices[i.masterId] ?? ''}
                      onChange={(e) => setPrices((p) => ({ ...p, [i.masterId]: e.target.value }))}
                      className="num h-10 w-full rounded-lg border border-line bg-card px-2.5 text-right text-sm outline-none focus:border-primary focus:ring-4 focus:ring-primary/15"
                    />
                    {v ? <p className="num mt-0.5 text-right text-[10px] text-muted">{money(v)}</p> : null}
                  </div>
                </div>
              )
            })}
          </div>
        </div>
      )}
    </Modal>
  )
}
