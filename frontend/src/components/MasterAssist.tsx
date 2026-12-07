import { useEffect, useId, useRef, useState, type InputHTMLAttributes, type ReactNode } from 'react'
import { http } from '../lib/http'
import {
  ATTRIBUTION,
  categoryLabel,
  codeTypeLabel,
  fetchMasterPhoto,
  lookupMasterCode,
  masterUnit,
  resolveMasterCategory,
  searchMaster,
  type MasterItem,
} from '../lib/masterCatalog'
import type { Category } from '../lib/posTypes'
import { Button, Icon } from './ui'

/**
 * Campo "Nombre" que también busca en el catálogo maestro: desde 2 letras muestra hasta 8 sugerencias debajo
 * (mouse, dedo o flechas + Enter). Si no se elige ninguna, lo escrito queda como nombre normal.
 */
export function MasterNameField({
  label,
  value,
  onChange,
  onPick,
  error,
  placeholder,
  autoFocus,
  onEnter,
  inputProps,
  hint,
  searchOff = false,
}: {
  label: string
  value: string
  onChange: (v: string) => void
  onPick: (item: MasterItem) => void
  error?: string
  placeholder?: string
  autoFocus?: boolean
  /** Enter sin sugerencia elegida (p. ej. guardar). */
  onEnter?: () => void
  inputProps?: InputHTMLAttributes<HTMLInputElement> & Record<string, unknown>
  hint?: ReactNode
  /** La tienda apagó las sugerencias del catálogo (Tipo de negocio): es un campo de texto normal. */
  searchOff?: boolean
}) {
  const id = useId()
  const [items, setItems] = useState<MasterItem[]>([])
  const [open, setOpen] = useState(false)
  const [active, setActive] = useState(-1)
  const [loading, setLoading] = useState(false)
  // Solo busca cuando la persona escribe (no cuando el nombre lo llenó el autollenado).
  const typed = useRef(false)
  const seq = useRef(0)

  useEffect(() => {
    if (!typed.current || searchOff) return
    const q = value.trim()
    if (q.length < 2) {
      setItems([])
      setOpen(false)
      return
    }
    const n = ++seq.current
    setLoading(true)
    const t = setTimeout(async () => {
      const r = await searchMaster(q)
      if (n !== seq.current) return
      setItems(r)
      setActive(-1)
      setOpen(r.length > 0)
      setLoading(false)
    }, 220)
    return () => clearTimeout(t)
  }, [value, searchOff])

  function pick(i: MasterItem) {
    typed.current = false
    setOpen(false)
    setItems([])
    onPick(i)
  }

  return (
    <div className="relative">
      <label htmlFor={id} className="mb-1.5 flex items-center gap-1 text-xs font-semibold tracking-wide text-muted uppercase">
        <span>{label}</span>
      </label>
      <div className="relative">
        <input
          id={id}
          {...inputProps}
          role="combobox"
          aria-expanded={open}
          aria-autocomplete="list"
          aria-controls={`${id}-list`}
          autoComplete="off"
          autoFocus={autoFocus}
          value={value}
          placeholder={placeholder}
          onChange={(e) => {
            typed.current = true
            onChange(e.target.value)
          }}
          onBlur={() => setTimeout(() => setOpen(false), 150)}
          onFocus={() => items.length > 0 && typed.current && setOpen(true)}
          onKeyDown={(e) => {
            if (open && e.key === 'ArrowDown') {
              e.preventDefault()
              setActive((a) => Math.min(a + 1, items.length - 1))
            } else if (open && e.key === 'ArrowUp') {
              e.preventDefault()
              setActive((a) => Math.max(a - 1, -1))
            } else if (e.key === 'Escape' && open) {
              e.preventDefault()
              e.stopPropagation()
              setOpen(false)
            } else if (e.key === 'Enter') {
              e.preventDefault()
              if (open && active >= 0) pick(items[active])
              else onEnter?.()
            }
          }}
          className={`h-12 w-full rounded-xl border bg-card px-3.5 pr-10 text-base text-ink outline-none transition placeholder:text-slate-400 focus:border-primary focus:ring-4 focus:ring-primary/15 ${
            error ? 'border-danger' : 'border-line'
          }`}
        />
        {!searchOff && <Icon name={loading ? 'progress_activity' : 'search'} className={`pointer-events-none absolute top-1/2 right-3 -translate-y-1/2 text-[18px] text-slate-400 ${loading ? 'animate-spin' : ''}`} />}
      </div>
      {error ? <p className="mt-1 text-xs font-medium text-danger-ink">{error}</p> : hint ? <div className="mt-1 text-xs text-muted">{hint}</div> : null}
      {open && (
        <ul
          id={`${id}-list`}
          role="listbox"
          className="absolute right-0 left-0 z-30 mt-1 max-h-72 overflow-y-auto rounded-xl border border-line bg-card py-1 shadow-xl"
        >
          {items.map((i, n) => (
            <li
              key={i.id ?? `off-${i.barcode}`}
              role="option"
              aria-selected={n === active}
              onMouseDown={(e) => {
                e.preventDefault()
                pick(i)
              }}
              onMouseEnter={() => setActive(n)}
              className={`cursor-pointer px-3 py-2 ${n === active ? 'bg-primary-soft' : ''}`}
            >
              <div className="flex items-center gap-2">
                {/* Dos líneas: en celular el final del nombre (media 375 ml / botella 750 ml) es justo lo que distingue. */}
                <span className="line-clamp-2 min-w-0 flex-1 text-sm leading-snug font-semibold text-ink">{i.displayName}</span>
                {i.inStoreProductId ? (
                  <span className="shrink-0 rounded-full bg-warning-soft px-2 py-0.5 text-[10px] font-bold text-warning-ink">Ya está en tu tienda</span>
                ) : i.status === 'OPEN_FOOD_FACTS' ? (
                  <span className="shrink-0 rounded-full bg-line-soft px-2 py-0.5 text-[10px] font-bold text-muted">Open Food Facts</span>
                ) : null}
              </div>
              <div className="flex flex-wrap gap-x-2 text-[11px] text-muted">
                {i.category && <span>{categoryLabel(i.category)}</span>}
                {codeTypeLabel(i) && <span>· {codeTypeLabel(i)}</span>}
                {i.barcode?.startsWith('770') && <span className="font-semibold text-success-ink">· Hecho en Colombia</span>}
                {i.barcode && <span className="num">· {i.barcode}</span>}
              </div>
            </li>
          ))}
          <li className="px-3 pt-1.5 pb-1 text-[10px] text-slate-400">{ATTRIBUTION}</li>
        </ul>
      )}
    </div>
  )
}

/** Lo que el catálogo llena en el formulario. */
export interface MasterFill {
  name: string
  /** Solo cuando el campo de código estaba vacío y la sugerencia trae su código de barras real. */
  barcode?: string
  brand?: string
  unit: string
  categoryId?: string
}

/**
 * Lógica compartida por "Producto rápido" y "Nuevo producto": busca el código en el catálogo, llena los campos al
 * elegir una sugerencia, resuelve la categoría, pregunta si un código distinto es el mismo producto u otra
 * presentación, avisa si el producto ya está en la tienda y ofrece la foto sugerida.
 */
export function useMasterAssist({
  enabled,
  onFill,
  onCategories,
}: {
  enabled: boolean
  onFill: (f: MasterFill) => void
  /** Categorías de la tienda actualizadas (cuando el catálogo crea una nueva). */
  onCategories: (c: Category[]) => void
}) {
  const [picked, setPicked] = useState<MasterItem | null>(null)
  const [notice, setNotice] = useState<'searching' | 'found' | 'notfound' | null>(null)
  const [conflict, setConflict] = useState<MasterItem | null>(null)
  const [relation, setRelation] = useState<'MISMO' | 'OTRA' | null>(null)
  const [photo, setPhoto] = useState<{ dataUrl: string; credit: string } | null>(null)
  const [usePhoto, setUsePhoto] = useState(true)
  const lastCode = useRef('')

  async function apply(i: MasterItem, fillCode = false) {
    setPicked(i)
    setRelation(null)
    const barcode = fillCode && i.codeType === 'REAL' && i.barcode ? i.barcode : undefined
    onFill({ name: i.displayName.slice(0, 160), brand: i.brand ?? undefined, unit: masterUnit(i.unit), barcode })
    if (i.category) {
      const c = await resolveMasterCategory(i.category)
      if (c) {
        try {
          onCategories(await http<Category[]>('/categories'))
        } catch {
          /* la lista vieja sirve */
        }
        onFill({ name: i.displayName.slice(0, 160), brand: i.brand ?? undefined, unit: masterUnit(i.unit), barcode, categoryId: String(c.id) })
      }
    }
    setPhoto(null)
    if (i.barcode) {
      const p = await fetchMasterPhoto(i.barcode)
      setPhoto(p)
      setUsePhoto(true)
    }
  }

  /** Al escanear o escribir el código (Enter o al salir del campo). Devuelve true si lo encontró. */
  async function checkCode(code: string): Promise<boolean> {
    const c = code.trim()
    if (!enabled || !c || c === lastCode.current) return false
    lastCode.current = c
    // Si no está en la base, el servidor pregunta en vivo a Open Food Facts (1 a 3 segundos).
    setNotice('searching')
    const i = await lookupMasterCode(c)
    if (i) {
      setNotice('found')
      setConflict(null)
      await apply(i)
      return true
    }
    setNotice('notfound')
    return false
  }

  /** Eligió una sugerencia por nombre. Si trae otro código real que el escaneado, hay que preguntar. */
  async function pickSuggestion(picked: MasterItem, currentCode: string) {
    const c = currentCode.trim()
    setNotice(null)
    // Sugerencia de Open Food Facts que aún no está en la base: al pedir su código, el servidor la guarda y la devuelve con id.
    let i = picked
    if (i.id == null && i.barcode) {
      setNotice('searching')
      i = (await lookupMasterCode(i.barcode)) ?? i
      setNotice(null)
    }
    if (i.codeType === 'REAL' && i.barcode && c && i.barcode !== c) setConflict(i)
    else setConflict(null)
    // Sin código escaneado: la sugerencia trae su código de barras (así el lector lo reconoce en la caja).
    await apply(i, !c)
  }

  function reset() {
    setPicked(null)
    setNotice(null)
    setConflict(null)
    setRelation(null)
    setPhoto(null)
    lastCode.current = ''
  }

  return {
    picked,
    notice,
    conflict,
    relation,
    setRelation,
    photo: photo && usePhoto ? photo.dataUrl : null,
    photoInfo: photo,
    usePhoto,
    setUsePhoto,
    checkCode,
    pickSuggestion,
    reset,
  }
}

export type MasterAssist = ReturnType<typeof useMasterAssist>

/** Avisos del autollenado: encontrado, no encontrado, ¿mismo producto u otra presentación?, ya está en tu tienda, foto. */
export function MasterNotices({
  assist,
  onUseExisting,
  existingLabel = 'Usar ese producto',
}: {
  assist: MasterAssist
  onUseExisting?: (productId: number) => void
  existingLabel?: string
}) {
  const { notice, picked, conflict, relation, setRelation, photoInfo, usePhoto, setUsePhoto } = assist
  return (
    <>
      {notice === 'searching' && (
        <div className="flex items-center gap-2 rounded-xl bg-line-soft px-3 py-2 text-sm text-muted">
          <Icon name="progress_activity" className="animate-spin text-[18px]" />
          <span>Buscando en la base de Ecomerxio y en Open Food Facts…</span>
        </div>
      )}
      {notice === 'found' && picked && (
        <div className="flex items-start gap-2 rounded-xl bg-success-soft px-3 py-2 text-sm text-success-ink">
          <Icon name="check_circle" className="mt-0.5 text-[18px]" />
          <span>
            <b>Encontrado en la base de Ecomerxio.</b> Revisa el nombre y pon el precio.
            {picked.status === 'EN_REVISION' && <span className="block text-xs">Lo agregaste tú antes; aún no está aprobado para todas las tiendas.</span>}
          </span>
        </div>
      )}
      {notice === 'notfound' && !picked && (
        <div className="flex items-start gap-2 rounded-xl bg-primary-soft px-3 py-2 text-sm text-ink">
          <Icon name="travel_explore" className="mt-0.5 text-[18px]" />
          <span>
            <b>No lo encontramos por el código.</b> Escribe el nombre y te mostramos parecidos; si no aparece, llénalo tú.
          </span>
        </div>
      )}
      {picked?.inStoreProductId && (
        <div className="rounded-xl border border-amber-200 bg-warning-soft px-3 py-2 text-sm text-warning-ink">
          <p>
            <b>Ya está en tu tienda:</b> {picked.inStoreName}. Para no repetirlo, usa ese producto.
          </p>
          {onUseExisting && (
            <Button size="sm" variant="secondary" className="mt-2" icon="arrow_forward" onClick={() => onUseExisting(picked.inStoreProductId!)}>
              {existingLabel}
            </Button>
          )}
        </div>
      )}
      {conflict && (
        <div className="rounded-xl border border-line bg-line-soft px-3 py-2 text-sm">
          <p className="text-ink">
            Este producto tiene otro código en la base (<span className="num">{conflict.barcode}</span>). ¿Qué es el que escaneaste?
          </p>
          <div className="mt-2 flex flex-wrap gap-2">
            <Button size="sm" variant={relation === 'MISMO' ? 'primary' : 'secondary'} onClick={() => setRelation('MISMO')}>
              El mismo producto, código nuevo
            </Button>
            <Button size="sm" variant={relation === 'OTRA' ? 'primary' : 'secondary'} onClick={() => setRelation('OTRA')}>
              Otra presentación
            </Button>
          </div>
          {relation === 'OTRA' && <p className="mt-1.5 text-xs text-muted">Cambia el nombre con el tamaño correcto (ej. 400 ml, 1 L). Se guarda tu código.</p>}
          {relation === 'MISMO' && <p className="mt-1.5 text-xs text-muted">Se guarda con el código que escaneaste.</p>}
        </div>
      )}
      {photoInfo && (
        <label className="flex cursor-pointer items-center gap-3 rounded-xl border border-line px-3 py-2">
          <img src={photoInfo.dataUrl} alt="" className="size-12 shrink-0 rounded-lg object-contain" />
          <span className="min-w-0 flex-1 text-sm">
            <span className="font-semibold text-ink">Usar esta foto</span>
            <span className="block text-[11px] text-muted">{photoInfo.credit}</span>
          </span>
          <input type="checkbox" className="size-5 accent-[var(--color-primary)]" checked={usePhoto} onChange={(e) => setUsePhoto(e.target.checked)} />
        </label>
      )}
    </>
  )
}
