import { useCallback, useEffect, useMemo, useState } from 'react'
import { Banner, Button, Card, EmptyState, Field, SelectField, Spinner, Toggle } from '../../components/ui'
import { api, ApiError } from '../../lib/api'
import { code128Bars, code128Printable } from '../../lib/code128'
import { useAuth } from '../../lib/auth'
import { money } from '../../lib/format'
import { fetchPosCatalog } from '../../lib/offline/posData'
import { UNIT_SHORT, type Category, type PosProduct } from '../../lib/posTypes'
import { fold } from '../../lib/search'
import { ean13Check } from '../../lib/scale'
import { WEIGHT_UNITS } from '../pos/ScaleModal'
import { Ean13 } from './ScaleLabelsPage'

const baseOf = (p: PosProduct) => p.presentations.find((x) => x.isBase) ?? p.presentations[0]
const codeOf = (p: PosProduct) => baseOf(p)?.barcode?.trim() ?? ''
/** Código que se puede dibujar como EAN-13 (13 dígitos con dígito de control correcto). */
const isEan13 = (c: string) => /^\d{13}$/.test(c) && ean13Check(c.slice(0, 12)) === Number(c[12])
/** Se puede imprimir: EAN-13 o, si no, Code 128 (códigos propios como "PAN-01"). */
const printable = (c: string) => isEan13(c) || code128Printable(c)

/**
 * Hoja de códigos para la caja: SOLO los productos con código propio de la tienda (fruver, granos, pan y todo lo que
 * no trae código de fábrica) y los que aún no tienen código. Los de código de fábrica no se manejan aquí.
 * Se imprimen para escanearlos de la hoja (plastificada junto a la caja) o pegarlos en canastas y estantes; los que se
 * venden por peso, al escanearlos, abren la báscula con el producto ya elegido.
 */
export default function CodeSheetPage() {
  const { me, can } = useAuth()
  const tenantId = me?.tenant.id
  const canEdit = can('PRODUCTOS_EDITAR')
  const [catalog, setCatalog] = useState<PosProduct[] | null>(null)
  const [categories, setCategories] = useState<Category[]>([])
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [categoryId, setCategoryId] = useState('')
  const [query, setQuery] = useState('')
  // Productos con código propio de la tienda (los que se manejan aquí).
  const [customIds, setCustomIds] = useState<Set<number>>(new Set())
  const [onlyWeight, setOnlyWeight] = useState(false)
  const [photos, setPhotos] = useState(true)
  const [size, setSize] = useState<'grande' | 'mediana' | 'pequena'>('mediana')
  const [skip, setSkip] = useState<Set<number>>(new Set())

  const load = useCallback(async () => {
    if (!tenantId) return
    try {
      const [c, cats, own] = await Promise.all([
        fetchPosCatalog(tenantId),
        api<Category[]>('/categories'),
        api<{ productIds: number[] }>('/products/custom-codes'),
      ])
      setCatalog(c.filter((p) => p.productType !== 'PADRE' && p.presentations.length > 0))
      setCategories(cats)
      setCustomIds(new Set(own.productIds))
    } catch {
      setError('No se pudo cargar el catálogo. Revisa la conexión.')
    }
  }, [tenantId])

  useEffect(() => {
    void load()
  }, [load])

  const catName = useMemo(() => new Map(categories.map((c) => [c.id, c.name])), [categories])

  const list = useMemo(() => {
    if (!catalog) return []
    const q = fold(query.trim())
    return catalog
      // Solo los de código propio y los que no tienen código: los de fábrica no se manejan aquí.
      .filter((p) => !codeOf(p) || customIds.has(p.id))
      .filter((p) => !onlyWeight || WEIGHT_UNITS.includes(p.unit))
      .filter((p) => !categoryId || String(p.categoryId ?? '') === categoryId)
      .filter((p) => !q || fold(p.name).includes(q) || p.sku.toLowerCase().includes(q) || codeOf(p).includes(q))
      .sort((a, b) => (catName.get(a.categoryId ?? 0) ?? 'zz').localeCompare(catName.get(b.categoryId ?? 0) ?? 'zz') || a.name.localeCompare(b.name))
  }, [catalog, query, customIds, onlyWeight, categoryId, catName])

  const chosen = list.filter((p) => !skip.has(p.id))
  const withoutCode = chosen.filter((p) => !codeOf(p))
  // Para ponerles código: todos los sin código que cumplen los filtros (aunque se hayan quitado de la hoja).
  const noCode = list.filter((p) => !codeOf(p))
  const notPrintable = chosen.filter((p) => codeOf(p) && !printable(codeOf(p)))
  const toPrint = chosen.filter((p) => printable(codeOf(p)))

  // Agrupados por categoría para que la hoja sea fácil de recorrer con el dedo.
  const groups = useMemo(() => {
    const m = new Map<string, PosProduct[]>()
    for (const p of toPrint) {
      const k = catName.get(p.categoryId ?? 0) ?? 'Sin categoría'
      m.set(k, [...(m.get(k) ?? []), p])
    }
    return [...m.entries()]
  }, [toPrint, catName])

  const toggle = (id: number) =>
    setSkip((s) => {
      const n = new Set(s)
      if (n.has(id)) n.delete(id)
      else n.add(id)
      return n
    })

  if (!catalog) return error ? <Banner>{error}</Banner> : <Spinner />

  const cols = size === 'grande' ? 'grid-cols-2 sm:grid-cols-3 print:grid-cols-3' : size === 'mediana' ? 'grid-cols-2 sm:grid-cols-4 print:grid-cols-4' : 'grid-cols-3 sm:grid-cols-5 print:grid-cols-5'
  const barH = size === 'grande' ? 46 : size === 'mediana' ? 40 : 34

  return (
    <div className="space-y-4">
      <div className="print:hidden">
        <h1 className="text-2xl font-bold tracking-tight">Hoja de códigos</h1>
        <p className="text-sm text-muted">
          Los productos que no traen código de fábrica (fruta, verdura, granos, pan): ponles tu propio código o uno automático, cámbialo
          cuando quieras e imprime la hoja. Plastifícala y déjala junto a la caja: se escanea de la hoja y, si se vende por peso, se abre la
          báscula con el producto ya elegido. Los productos con código de fábrica no aparecen aquí.
        </p>
      </div>

      <Card className="space-y-3 p-4 print:hidden">
        <div className="grid gap-3 sm:grid-cols-[1fr_1fr_160px]">
          <Field label="Buscar" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Tomate, papa, 1001…" />
          <SelectField label="Categoría" value={categoryId} onChange={(e) => setCategoryId(e.target.value)}>
            <option value="">Todas</option>
            {categories
              .filter((c) => c.active)
              .map((c) => (
                <option key={c.id} value={c.id}>
                  {c.name}
                </option>
              ))}
          </SelectField>
          <SelectField label="Tamaño" value={size} onChange={(e) => setSize(e.target.value as typeof size)}>
            <option value="grande">Grande (3 por fila)</option>
            <option value="mediana">Mediana (4 por fila)</option>
            <option value="pequena">Pequeña (5 por fila)</option>
          </SelectField>
        </div>
        <div className="flex flex-wrap gap-x-6 gap-y-2">
          <Toggle checked={onlyWeight} onChange={setOnlyWeight} label="Solo los que se venden por peso" />
          <Toggle checked={photos} onChange={setPhotos} label="Con foto" />
        </div>

        {notice && <Banner tone="success">{notice}</Banner>}
        {error && <Banner>{error}</Banner>}
        {noCode.length > 0 && canEdit && (
          <AssignCodesPanel
            products={noCode}
            catName={catName}
            onDone={(msg) => {
              setNotice(msg)
              void load()
            }}
          />
        )}
        {withoutCode.length > 0 && !canEdit && (
          <Banner tone="warning">
            {withoutCode.length === 1 ? '1 producto no tiene' : `${withoutCode.length} productos no tienen`} código de barras. Pídele a quien maneja
            los productos que les ponga uno.
          </Banner>
        )}
        {canEdit && list.some((p) => customIds.has(p.id) && codeOf(p)) && (
          <EditCodesPanel
            products={list.filter((p) => customIds.has(p.id) && codeOf(p))}
            catName={catName}
            onDone={(msg) => {
              setNotice(msg)
              void load()
            }}
          />
        )}
        {notPrintable.length > 0 && (
          <p className="text-xs text-muted">
            {notPrintable.length} con un código que no se puede imprimir ({notPrintable.slice(0, 3).map((p) => p.name).join(', ')}
            {notPrintable.length > 3 ? '…' : ''}) no salen en la hoja.
          </p>
        )}
        <div className="flex flex-wrap items-center gap-2">
          <Button icon="print" disabled={toPrint.length === 0} onClick={() => window.print()}>
            Imprimir {toPrint.length} códigos
          </Button>
          {skip.size > 0 && (
            <Button variant="ghost" onClick={() => setSkip(new Set())}>
              Volver a incluir {skip.size} quitados
            </Button>
          )}
          <span className="text-xs text-muted">Toca una tarjeta para quitarla de la hoja.</span>
        </div>
      </Card>

      {list.length === 0 ? (
        <EmptyState
          icon="barcode"
          title="No hay productos con estos filtros"
          text="Aquí salen solo los productos sin código de fábrica (los que no traen código o a los que les pusiste uno propio). Prueba con otra categoría o búsqueda."
        />
      ) : (
        <>
          {/* Los quitados se ven tenues en pantalla y no salen al imprimir. */}
          {list.some((p) => skip.has(p.id) && printable(codeOf(p))) && (
            <div className="flex flex-wrap gap-2 print:hidden">
              {list
                .filter((p) => skip.has(p.id) && printable(codeOf(p)))
                .map((p) => (
                  <button key={p.id} type="button" onClick={() => toggle(p.id)} className="rounded-full bg-line-soft px-3 py-1 text-xs text-muted line-through">
                    {p.name}
                  </button>
                ))}
            </div>
          )}
          {groups.map(([name, items]) => (
            <section key={name} className="break-inside-avoid-page">
              <h2 className="mb-2 text-sm font-bold tracking-wide text-muted uppercase print:text-black">{name}</h2>
              <div className={`grid gap-2 ${cols}`}>
                {items.map((p) => {
                  const base = baseOf(p)!
                  const unit = WEIGHT_UNITS.includes(p.unit) ? (UNIT_SHORT[p.unit] ?? p.unit.toLowerCase()) : base.name.toLowerCase()
                  return (
                    <button
                      type="button"
                      key={p.id}
                      onClick={() => toggle(p.id)}
                      title="Quitar de la hoja"
                      className="flex break-inside-avoid flex-col rounded-lg border border-black/30 bg-white p-2 text-left text-black"
                    >
                      <div className="flex items-center gap-2">
                        {photos && p.photo && <img src={p.photo} alt="" className="h-10 w-10 shrink-0 object-contain" />}
                        <div className="min-w-0 flex-1">
                          <div className={`font-bold leading-tight ${size === 'pequena' ? 'text-xs' : 'text-sm'}`}>{p.name}</div>
                          <div className="num text-[11px]">
                            {money(Number(base.price))} / {unit}
                            {WEIGHT_UNITS.includes(p.unit) ? ' · se pesa' : ''}
                          </div>
                        </div>
                      </div>
                      {isEan13(codeOf(p)) ? <Ean13 code={codeOf(p)} height={barH} /> : <Code128 code={codeOf(p)} height={barH} />}
                    </button>
                  )
                })}
              </div>
            </section>
          ))}
        </>
      )}
    </div>
  )
}

/**
 * Productos sin código: la tienda elige a cuáles ponerles código y, si quiere, escribe el suyo (el que ya usa en sus
 * etiquetas o en su lista). Vacío = el POS genera uno interno. Antes de guardar se revisa que ningún código esté en uso
 * por otro producto, repetido o mal escrito; si uno no sirve, no se guarda ninguno.
 */
function AssignCodesPanel({ products, catName, onDone }: { products: PosProduct[]; catName: Map<number, string>; onDone: (msg: string) => void }) {
  const [picked, setPicked] = useState<Set<number>>(new Set())
  const [codes, setCodes] = useState<Record<number, string>>({})
  const [conflicts, setConflicts] = useState<Record<number, string>>({})
  const [checking, setChecking] = useState(false)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const [open, setOpen] = useState(products.length <= 30)

  // Si un producto sale de la lista (ya tiene código), se quita de lo elegido.
  const ids = useMemo(() => new Set(products.map((p) => p.id)), [products])
  const chosen = products.filter((p) => picked.has(p.id))
  const typed = chosen.filter((p) => (codes[p.id] ?? '').trim())

  // Revisión en el servidor de lo escrito, un momento después de dejar de escribir.
  const typedKey = typed.map((p) => `${p.id}:${codes[p.id]!.trim()}`).join('|')
  useEffect(() => {
    if (!typedKey) {
      setConflicts({})
      return
    }
    setChecking(true)
    const t = setTimeout(async () => {
      try {
        const items = typedKey.split('|').map((x) => {
          const i = x.indexOf(':')
          return { productId: Number(x.slice(0, i)), code: x.slice(i + 1) }
        })
        const r = await api<{ conflicts: { productId: number; message: string }[] }>('/products/internal-barcodes/check', { body: { items } })
        setConflicts(Object.fromEntries(r.conflicts.map((c) => [c.productId, c.message])))
      } catch {
        /* sin conexión: el servidor vuelve a revisar al guardar */
      } finally {
        setChecking(false)
      }
    }, 400)
    return () => clearTimeout(t)
  }, [typedKey])

  const toggle = (id: number) =>
    setPicked((s) => {
      const n = new Set(s)
      if (n.has(id)) n.delete(id)
      else n.add(id)
      return n
    })

  const bad = chosen.filter((p) => conflicts[p.id]).length

  async function save() {
    setSaving(true)
    setError('')
    try {
      const items = chosen.filter((p) => ids.has(p.id)).map((p) => ({ productId: p.id, code: (codes[p.id] ?? '').trim() || undefined }))
      const r = await api<{ assigned: number }>('/products/internal-barcodes', { body: { items } })
      setPicked(new Set())
      setCodes({})
      onDone(`Listo: ${r.assigned} ${r.assigned === 1 ? 'producto ya tiene' : 'productos ya tienen'} su código de barras.`)
    } catch (e) {
      setError(e instanceof Error && e.message ? e.message : 'No se pudieron guardar los códigos.')
    } finally {
      setSaving(false)
    }
  }

  return (
    <div className="space-y-3 rounded-xl border border-warning/40 bg-warning-soft/40 p-3">
      <div className="flex flex-wrap items-center gap-2">
        <div className="min-w-0 flex-1">
          <div className="text-sm font-semibold">
            {products.length === 1 ? '1 producto sin código' : `${products.length} productos sin código`}
          </div>
          <div className="text-xs text-muted">
            Elige a cuáles ponerles código. Escribe el tuyo o déjalo vacío y el POS les pone uno automático (empieza por 299).
          </div>
        </div>
        <Button size="sm" variant="secondary" onClick={() => setOpen((o) => !o)}>
          {open ? 'Ocultar lista' : 'Ver lista'}
        </Button>
      </div>
      {open && (
        <>
          <div className="flex flex-wrap items-center gap-3 text-xs">
            <button type="button" className="font-semibold text-primary" onClick={() => setPicked(new Set(products.map((p) => p.id)))}>
              Elegir todos ({products.length})
            </button>
            {picked.size > 0 && (
              <button type="button" className="font-semibold text-muted" onClick={() => setPicked(new Set())}>
                Quitar selección
              </button>
            )}
          </div>
          <div className="max-h-[50vh] divide-y divide-line-soft overflow-y-auto rounded-lg border border-line bg-card">
            {products.map((p) => {
              const why = picked.has(p.id) ? conflicts[p.id] : undefined
              return (
                <div key={p.id} className="flex flex-wrap items-center gap-2 px-3 py-2">
                  <input type="checkbox" checked={picked.has(p.id)} onChange={() => toggle(p.id)} aria-label={`Elegir ${p.name}`} className="h-4 w-4 accent-primary" />
                  <div className="min-w-[8rem] flex-1">
                    <div className="text-sm font-medium leading-tight">{p.name}</div>
                    <div className="text-[11px] text-muted">
                      {catName.get(p.categoryId ?? 0) ?? 'Sin categoría'} · {p.sku}
                    </div>
                  </div>
                  <div className="w-full sm:w-56">
                    <input
                      value={codes[p.id] ?? ''}
                      onChange={(e) => {
                        const v = e.target.value
                        setCodes((c) => ({ ...c, [p.id]: v }))
                        if (v.trim()) setPicked((s) => (s.has(p.id) ? s : new Set(s).add(p.id)))
                      }}
                      placeholder={picked.has(p.id) ? 'Automático' : 'Código propio (opcional)'}
                      aria-label={`Código de ${p.name}`}
                      aria-invalid={!!why}
                      className={`h-9 w-full rounded-lg border bg-card px-2 font-mono text-sm ${why ? 'border-danger' : 'border-line'}`}
                    />
                    {why && <div className="mt-0.5 text-[11px] text-danger-ink">{why}</div>}
                  </div>
                </div>
              )
            })}
          </div>
          {error && <Banner>{error}</Banner>}
          <div className="flex flex-wrap items-center gap-2">
            <Button icon="barcode" disabled={chosen.length === 0 || bad > 0 || checking} loading={saving} onClick={() => void save()}>
              {chosen.length === 0 ? 'Elige productos' : `Poner código a ${chosen.length}`}
            </Button>
            <span className="text-xs text-muted">
              {bad > 0
                ? `${bad} ${bad === 1 ? 'código no se puede usar' : 'códigos no se pueden usar'}: corrígelos para guardar.`
                : checking
                  ? 'Revisando códigos…'
                  : `${typed.length} propios · ${chosen.length - typed.length} automáticos. Todos salen en la hoja impresa.`}
            </span>
          </div>
        </>
      )}
    </div>
  )
}

/** Códigos propios ya puestos: se pueden cambiar uno por uno, revisando antes que el nuevo no lo use otro producto. */
function EditCodesPanel({ products, catName, onDone }: { products: PosProduct[]; catName: Map<number, string>; onDone: (msg: string) => void }) {
  const [open, setOpen] = useState(false)
  const [query, setQuery] = useState('')
  const [editing, setEditing] = useState<number | null>(null)
  const [value, setValue] = useState('')
  const [problem, setProblem] = useState('')
  const [checking, setChecking] = useState(false)
  const [saving, setSaving] = useState(false)

  const shown = useMemo(() => {
    const q = fold(query.trim())
    return q ? products.filter((p) => fold(p.name).includes(q) || codeOf(p).toLowerCase().includes(q)) : products
  }, [products, query])

  // Revisa el código nuevo un momento después de dejar de escribir.
  useEffect(() => {
    const code = value.trim()
    const current = products.find((p) => p.id === editing)
    if (editing == null || !code || code === (current ? codeOf(current) : '')) {
      setProblem('')
      return
    }
    setChecking(true)
    const t = setTimeout(async () => {
      try {
        const r = await api<{ conflicts: { message: string }[] }>('/products/internal-barcodes/check', { body: { items: [{ productId: editing, code }] } })
        setProblem(r.conflicts[0]?.message ?? '')
      } catch {
        /* el servidor vuelve a revisar al guardar */
      } finally {
        setChecking(false)
      }
    }, 400)
    return () => clearTimeout(t)
  }, [value, editing, products])

  async function save(p: PosProduct) {
    setSaving(true)
    try {
      await api(`/products/${p.id}/custom-code`, { method: 'PUT', body: { code: value.trim() } })
      setEditing(null)
      onDone(`Código de ${p.name} cambiado a ${value.trim()}.`)
    } catch (e) {
      setProblem(e instanceof ApiError ? Object.values(e.fields)[0] ?? e.message : 'No se pudo guardar el código.')
    } finally {
      setSaving(false)
    }
  }

  return (
    <div className="space-y-3 rounded-xl border border-line p-3">
      <div className="flex flex-wrap items-center gap-2">
        <div className="min-w-0 flex-1">
          <div className="text-sm font-semibold">{products.length === 1 ? '1 producto con código propio' : `${products.length} productos con código propio`}</div>
          <div className="text-xs text-muted">Puedes cambiar su código. Los productos con código de fábrica no se manejan aquí.</div>
        </div>
        <Button size="sm" variant="secondary" onClick={() => setOpen((o) => !o)}>
          {open ? 'Ocultar' : 'Cambiar códigos'}
        </Button>
      </div>
      {open && (
        <>
          {products.length > 8 && <Field label="Buscar" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Nombre o código" />}
          <div className="max-h-[50vh] divide-y divide-line-soft overflow-y-auto rounded-lg border border-line bg-card">
            {shown.map((p) => (
              <div key={p.id} className="flex flex-wrap items-center gap-2 px-3 py-2">
                <div className="min-w-[8rem] flex-1">
                  <div className="text-sm font-medium leading-tight">{p.name}</div>
                  <div className="text-[11px] text-muted">{catName.get(p.categoryId ?? 0) ?? 'Sin categoría'}</div>
                </div>
                {editing === p.id ? (
                  <div className="w-full space-y-1 sm:w-auto">
                    <div className="flex gap-2">
                      <input
                        autoFocus
                        value={value}
                        onChange={(e) => setValue(e.target.value)}
                        aria-label={`Nuevo código de ${p.name}`}
                        aria-invalid={!!problem}
                        className={`h-9 w-full rounded-lg border bg-card px-2 font-mono text-sm sm:w-48 ${problem ? 'border-danger' : 'border-line'}`}
                      />
                      <Button
                        size="sm"
                        loading={saving}
                        disabled={!value.trim() || !!problem || checking || value.trim() === codeOf(p)}
                        onClick={() => void save(p)}
                      >
                        Guardar
                      </Button>
                      <Button size="sm" variant="ghost" onClick={() => setEditing(null)}>
                        Cancelar
                      </Button>
                    </div>
                    {problem && <div className="text-[11px] text-danger-ink">{problem}</div>}
                  </div>
                ) : (
                  <>
                    <span className="font-mono text-sm">{codeOf(p)}</span>
                    <Button
                      size="sm"
                      variant="secondary"
                      icon="edit"
                      onClick={() => {
                        setEditing(p.id)
                        setValue(codeOf(p))
                        setProblem('')
                      }}
                    >
                      Cambiar
                    </Button>
                  </>
                )}
              </div>
            ))}
          </div>
        </>
      )}
    </div>
  )
}

function Code128({ code, height = 46 }: { code: string; height?: number }) {
  const bars = code128Bars(code)
  const w = 2
  return (
    <svg viewBox={`0 0 ${(bars.length + 20) * w} ${height + 14}`} className="h-auto w-full" role="img" aria-label={`Código ${code}`}>
      <rect width="100%" height="100%" fill="#fff" />
      {bars.split('').map((b, i) => (b === '1' ? <rect key={i} x={(i + 10) * w} y={2} width={w} height={height} fill="#000" /> : null))}
      <text x="50%" y={height + 12} textAnchor="middle" fontFamily="monospace" fontSize="11" fill="#000" letterSpacing="1">
        {code}
      </text>
    </svg>
  )
}
