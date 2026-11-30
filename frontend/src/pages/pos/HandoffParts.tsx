import { useMemo, useState } from 'react'
import { Banner, Button, Field, Icon, Modal } from '../../components/ui'
import { api, ApiError } from '../../lib/api'
import { cashSuggestions } from '../../lib/cart'
import { money } from '../../lib/format'
import { METHOD_ICONS, METHOD_LABELS, type SaleDto } from '../../lib/posTypes'
import type { Floor, Handoff } from '../../lib/restaurantTypes'

/**
 * El mesero cobra en la mesa y entrega a la caja: cómo pagó el cliente, con cuánto (para saber el cambio), la propina y
 * una nota. La caja ve la cuenta en "Entregadas a caja" y confirma el cobro con todo ya puesto.
 */
export function HandoffModal({
  sale,
  methods,
  tipPct,
  onClose,
  onDone,
}: {
  sale: SaleDto
  /** Medios de pago de la tienda (sin fiado: ese lo registra la caja con los datos del cliente). */
  methods: string[]
  /** Propina sugerida en %, o null si la tienda no recibe propinas. */
  tipPct: number | null
  onClose: () => void
  onDone: (s: SaleDto) => void
}) {
  const total = Number(sale.total)
  const usable = methods.filter((m) => m !== 'FIADO')
  const [method, setMethod] = useState(usable.includes('EFECTIVO') ? 'EFECTIVO' : (usable[0] ?? 'EFECTIVO'))
  const [received, setReceived] = useState<number | null>(null)
  const [custom, setCustom] = useState('')
  const [reference, setReference] = useState('')
  const [tipMode, setTipMode] = useState<'none' | 'suggested' | 'custom'>('none')
  const [tipCustom, setTipCustom] = useState('')
  const [note, setNote] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const suggested = tipPct ? Math.round((total * tipPct) / 100 / 100) * 100 : 0
  const tip = tipMode === 'suggested' ? suggested : tipMode === 'custom' ? Number(tipCustom.replace(/\D/g, '')) || 0 : 0
  const cash = method === 'EFECTIVO'
  // En efectivo la propina sale del mismo billete (lo normal en la mesa).
  const due = total + (cash ? tip : 0)
  const paidWith = custom ? Number(custom.replace(/\D/g, '')) || 0 : (received ?? due)
  const change = cash ? paidWith - due : 0
  const bills = useMemo(() => cashSuggestions(due).filter((v) => v > due).slice(0, 4), [due])

  async function submit() {
    setError('')
    if (cash && paidWith < due) return setError(`Faltan ${money(due - paidWith)}`)
    setBusy(true)
    try {
      const s = await api<SaleDto>(`/restaurant/accounts/${sale.id}/handoff`, {
        body: {
          method,
          received: cash ? paidWith : undefined,
          tip: tip || undefined,
          tipMethod: tip ? method : undefined,
          reference: !cash && reference.trim() ? reference.trim() : undefined,
          note: note.trim() || undefined,
        },
      })
      onDone(s)
    } catch (e) {
      setError(e instanceof ApiError ? (Object.values(e.fields)[0] ?? e.message) : 'No se pudo entregar')
    } finally {
      setBusy(false)
    }
  }

  const choice = (on: boolean) => `num h-11 rounded-xl border-2 px-3 text-sm font-bold ${on ? 'border-primary bg-primary-tint' : 'border-line'}`

  return (
    <Modal
      open
      title={`Cobrar ${sale.accountLabel ?? 'la mesa'}`}
      onClose={onClose}
      footer={
        <Button className="w-full" size="lg" icon="payments" loading={busy} onClick={submit}>
          Entregar a caja
        </Button>
      }
    >
      <div className="space-y-4">
        {error && <Banner>{error}</Banner>}
        <div className="rounded-2xl bg-navy p-4 text-white">
          <div className="text-[11px] font-bold tracking-[0.08em] text-blue-200 uppercase">Total de la cuenta</div>
          <div className="num text-[34px] leading-tight font-extrabold">{money(total)}</div>
          {tip > 0 && (
            <div className="num text-xs text-slate-300">
              + propina {money(tip)} = {money(total + tip)}
            </div>
          )}
        </div>

        <div>
          <div className="mb-1.5 text-sm font-semibold">¿Cómo paga?</div>
          <div className="grid grid-cols-3 gap-2">
            {usable.map((m) => (
              <button
                key={m}
                type="button"
                onClick={() => setMethod(m)}
                aria-pressed={method === m}
                className={`flex h-14 flex-col items-center justify-center rounded-xl border-2 text-xs font-bold ${
                  method === m ? 'border-primary bg-primary-tint text-primary-active' : 'border-line bg-card text-ink'
                }`}
              >
                <Icon name={METHOD_ICONS[m] ?? 'payments'} className="text-[20px]" />
                {METHOD_LABELS[m] ?? m}
              </button>
            ))}
          </div>
        </div>

        {cash ? (
          <div className="space-y-2">
            <div className="text-sm font-semibold">¿Con cuánto paga?</div>
            <div className="flex flex-wrap gap-2">
              <button type="button" onClick={() => (setReceived(null), setCustom(''))} className={choice(!custom && received === null)}>
                Exacto
              </button>
              {bills.map((b) => (
                <button key={b} type="button" onClick={() => (setReceived(b), setCustom(''))} className={choice(!custom && received === b)}>
                  {money(b)}
                </button>
              ))}
            </div>
            <Field label="Otro valor" inputMode="numeric" value={custom} onChange={(e) => setCustom(e.target.value.replace(/\D/g, ''))} placeholder="Ej. 70000" />
            <div className={`num flex justify-between rounded-xl px-3 py-2.5 text-base font-bold ${change < 0 ? 'bg-danger-soft text-danger-ink' : 'bg-success-soft text-success-ink'}`}>
              <span>{change < 0 ? 'Falta' : 'Cambio a devolver'}</span>
              <span>{money(Math.abs(change))}</span>
            </div>
          </div>
        ) : (
          <Field
            label="Referencia (opcional)"
            value={reference}
            onChange={(e) => setReference(e.target.value)}
            placeholder={method === 'TARJETA' ? 'Número de aprobación del datáfono' : 'Últimos dígitos de la transferencia'}
          />
        )}

        {tipPct !== null && (
          <div className="space-y-2">
            <div className="text-sm font-semibold">Propina voluntaria</div>
            <div className="flex flex-wrap gap-2">
              <button type="button" onClick={() => setTipMode('none')} aria-pressed={tipMode === 'none'} className={choice(tipMode === 'none')}>
                Sin propina
              </button>
              <button type="button" onClick={() => setTipMode('suggested')} aria-pressed={tipMode === 'suggested'} className={choice(tipMode === 'suggested')}>
                {tipPct} % · {money(suggested)}
              </button>
              <button type="button" onClick={() => setTipMode('custom')} aria-pressed={tipMode === 'custom'} className={choice(tipMode === 'custom')}>
                Otra
              </button>
            </div>
            {tipMode === 'custom' && (
              <Field label="Valor de la propina" inputMode="numeric" value={tipCustom} onChange={(e) => setTipCustom(e.target.value.replace(/\D/g, ''))} />
            )}
          </div>
        )}

        <Field label="Nota para la caja (opcional)" value={note} onChange={(e) => setNote(e.target.value)} placeholder="Ej. quieren factura a nombre de la empresa" />
        <p className="text-xs text-muted">La caja confirma el cobro con estos datos y la mesa queda libre. Si el cliente cambia de idea, puedes deshacer la entrega.</p>
      </div>
    </Modal>
  )
}

/** Aviso en la cuenta cuando ya se entregó a caja, con la opción de deshacer. */
export function HandoffNotice({ handoff, onUndo, busy }: { handoff: Handoff; onUndo: () => void; busy: boolean }) {
  return (
    <div className="flex items-center gap-2 rounded-xl bg-wallet-soft px-3 py-2.5 text-sm text-wallet-ink">
      <Icon name="payments" className="text-[20px]" />
      <span className="flex-1 font-semibold">
        Entregada a caja · {METHOD_LABELS[handoff.method] ?? handoff.method}
        {handoff.method === 'EFECTIVO' && <> · recibió {money(handoff.received)}</>}
      </span>
      <button type="button" disabled={busy} onClick={onUndo} className="text-xs font-bold underline">
        Deshacer
      </button>
    </div>
  )
}

/** Mesas del mesero a un toque, encima de la cuenta: pasar de una mesa a otra sin volver al plano. */
export function TableSwitcher({
  floor,
  currentId,
  myName,
  onOpen,
  onFloor,
}: {
  floor: Floor
  currentId: number
  myName?: string
  onOpen: (accountId: number) => void
  onFloor: () => void
}) {
  const mine = floor.tables.filter((t) => t.accounts.some((a) => a.mine && a.waiterName === myName))
  if (mine.length < 2) return null
  return (
    <div className="-mx-4 flex items-center gap-1.5 overflow-x-auto border-b border-line-soft px-4 py-2" aria-label="Mis mesas">
      {mine.map((t) => {
        const own = t.accounts.filter((a) => a.mine && a.waiterName === myName)
        const here = t.accounts.some((a) => a.id === currentId)
        const ready = t.accounts.reduce((s, a) => s + a.ready, 0)
        return (
          <button
            key={t.id}
            type="button"
            onClick={() => (here ? undefined : own.length > 1 ? onFloor() : onOpen(own[0]!.id))}
            aria-current={here ? 'true' : undefined}
            className={`flex h-9 shrink-0 items-center gap-1 rounded-xl px-3 text-xs font-bold ${here ? 'bg-primary text-white' : 'bg-line-soft text-ink'}`}
          >
            {t.name}
            {ready > 0 && (
              <span className={`flex items-center rounded-full px-1 text-[10px] ${here ? 'bg-white/25' : 'bg-success text-white'}`}>
                <Icon name="room_service" className="text-[12px]" />
                {ready}
              </span>
            )}
            {t.state === 'EN_CAJA' && <Icon name="payments" className="text-[14px]" />}
          </button>
        )
      })}
      <button type="button" onClick={onFloor} className="flex h-9 shrink-0 items-center gap-1 rounded-xl border border-dashed border-line px-3 text-xs font-semibold text-muted">
        <Icon name="add" className="text-[16px]" /> Otra mesa
      </button>
    </div>
  )
}
