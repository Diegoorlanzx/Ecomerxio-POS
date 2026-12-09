import { useCallback, useEffect, useMemo, useState } from 'react'
import { Banner, Button, Card, EmptyState, Field, SelectField, Spinner, Toggle } from '../../components/ui'
import { api } from '../../lib/api'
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
const printable = (c: string) => /^\d{13}$/.test(c) && ean13Check(c.slice(0, 12)) === Number(c[12])
/** Sin código de fábrica: sin código, o con uno de uso interno (empieza por 2). */
const isLoose = (p: PosProduct) => {
  const c = codeOf(p)
  return !c || c.startsWith('2')
}

/**
 * Hoja de códigos para la caja: fruver, granos, pan y todo lo que no trae código de fábrica, con su código de
 * barras para escanearlo de la hoja (plastificada junto a la caja) o pegarlo en canastas y estantes.
 * Los que se venden por peso, al escanearlos, abren la báscula con el producto ya elegido.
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
  const [onlyLoose, setOnlyLoose] = useState(true)
  const [onlyWeight, setOnlyWeight] = useState(false)
  const [photos, setPhotos] = useState(true)
  const [size, setSize] = useState<'grande' | 'mediana' | 'pequena'>('mediana')
  const [skip, setSkip] = useState<Set<number>>(new Set())
  const [busy, setBusy] = useState(false)

  const load = useCallback(async () => {
    if (!tenantId) return
    try {
      const [c, cats] = await Promise.all([fetchPosCatalog(tenantId), api<Category[]>('/categories')])
      setCatalog(c.filter((p) => p.productType !== 'PADRE' && p.presentations.length > 0))
      setCategories(cats)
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
      .filter((p) => !onlyLoose || isLoose(p))
      .filter((p) => !onlyWeight || WEIGHT_UNITS.includes(p.unit))
      .filter((p) => !categoryId || String(p.categoryId ?? '') === categoryId)
      .filter((p) => !q || fold(p.name).includes(q) || p.sku.toLowerCase().includes(q) || codeOf(p).includes(q))
      .sort((a, b) => (catName.get(a.categoryId ?? 0) ?? 'zz').localeCompare(catName.get(b.categoryId ?? 0) ?? 'zz') || a.name.localeCompare(b.name))
  }, [catalog, query, onlyLoose, onlyWeight, categoryId, catName])

  const chosen = list.filter((p) => !skip.has(p.id))
  const withoutCode = chosen.filter((p) => !codeOf(p))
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

  async function giveCodes() {
    setBusy(true)
    setError('')
    try {
      const r = await api<{ assigned: number }>('/products/internal-barcodes', { body: { productIds: withoutCode.map((p) => p.id) } })
      setNotice(`Listo: ${r.assigned} productos ya tienen su código de barras.`)
      await load()
    } catch (e) {
      setError(e instanceof Error && e.message ? e.message : 'No se pudieron generar los códigos.')
    } finally {
      setBusy(false)
    }
  }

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
          Imprime los códigos de lo que no trae código de fábrica (fruta, verdura, granos, pan). Plastifica la hoja y déjala junto a la caja:
          se escanea de la hoja y, si se vende por peso, se abre la báscula con el producto ya elegido.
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
          <Toggle checked={onlyLoose} onChange={setOnlyLoose} label="Solo sin código de fábrica" />
          <Toggle checked={onlyWeight} onChange={setOnlyWeight} label="Solo los que se venden por peso" />
          <Toggle checked={photos} onChange={setPhotos} label="Con foto" />
        </div>

        {notice && <Banner tone="success">{notice}</Banner>}
        {error && <Banner>{error}</Banner>}
        {withoutCode.length > 0 && (
          <Banner tone="warning">
            <div className="flex flex-wrap items-center gap-2">
              <span className="flex-1">
                {withoutCode.length === 1 ? '1 producto no tiene' : `${withoutCode.length} productos no tienen`} código de barras
                {canEdit ? '. Dales uno de la tienda para poder imprimirlos.' : '. Pídele a quien maneja los productos que les genere uno.'}
              </span>
              {canEdit && (
                <Button size="sm" icon="barcode" disabled={busy} onClick={() => void giveCodes()}>
                  {busy ? 'Generando…' : 'Generar códigos'}
                </Button>
              )}
            </div>
          </Banner>
        )}
        {notPrintable.length > 0 && (
          <p className="text-xs text-muted">
            {notPrintable.length} con un código que no es EAN-13 ({notPrintable.slice(0, 3).map((p) => p.name).join(', ')}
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
          text={onlyLoose ? 'Quita "Solo sin código de fábrica" para ver todo el catálogo.' : 'Prueba con otra categoría o búsqueda.'}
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
                      <Ean13 code={codeOf(p)} height={barH} />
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
