import { useEffect, useState } from 'react'
import { Banner, Button, Field, Modal, SelectField } from '../../components/ui'
import { CategoryPicker } from '../../components/CategoryPicker'
import { MasterNameField, MasterNotices, useMasterAssist } from '../../components/MasterAssist'
import { ATTRIBUTION, reportMasterCreated } from '../../lib/masterCatalog'
import { ApiError, http } from '../../lib/http'
import { useAuth } from '../../lib/auth'
import { money } from '../../lib/format'
import { UNIT_LABELS, type Category, type ProductDto } from '../../lib/posTypes'
import { EXISTING_KEYS, ExistingProductNotice } from './ExistingProductNotice'

/**
 * Producto rápido: lo esencial para crear UN producto en segundos (nombre, precio, código, cuántos hay,
 * categoría). Lo demás toma los valores de la tienda y se completa después en la ficha.
 * Se usa en Inventario y en la caja (al escanear un código que no existe).
 * Catálogo maestro: al escanear un código conocido, o al elegir una sugerencia en el Nombre, se llenan nombre, marca,
 * unidad, categoría y foto; solo falta el precio.
 */
export function QuickProductModal({
  categories,
  defaultTax,
  initialBarcode = '',
  initialName = '',
  submitLabel = 'Crear producto',
  onClose,
  onCreated,
  onMore,
  onExisting,
  suggestions = true,
}: {
  categories: Category[]
  defaultTax: { name: string; rate: number }
  initialBarcode?: string
  initialName?: string
  submitLabel?: string
  onClose: () => void
  onCreated: (p: ProductDto) => void
  /** Guardar y abrir la ficha completa (solo en Inventario). */
  onMore?: (p: ProductDto) => void
  /** Eligió un producto que ya está en la tienda (para no repetirlo). Sin esto se usa onCreated. */
  onExisting?: (p: ProductDto) => void
  /** Sugerencias del catálogo (Tipo de negocio). Apagadas = se llena todo a mano. */
  suggestions?: boolean
}) {
  const { can } = useAuth()
  const seeCosts = can('COSTOS_VER')
  const [f, setF] = useState({ name: initialName, barcode: initialBarcode, price: '', cost: '', stock: '', unit: 'UNIDAD', categoryId: '', brand: '' })
  const [cats, setCats] = useState<Category[]>(categories)
  const focusPrice = () => setTimeout(() => document.querySelector<HTMLInputElement>('[data-quick-price]')?.focus(), 30)
  const assist = useMasterAssist({
    enabled: suggestions,
    onFill: (m) => setF((x) => ({ ...x, name: m.name, unit: m.unit, brand: m.brand ?? '', categoryId: m.categoryId ?? x.categoryId, barcode: x.barcode || m.barcode || '' })),
    onCategories: setCats,
  })
  // Llegó con un código escaneado en la caja: se busca en el catálogo de una vez.
  useEffect(() => {
    if (initialBarcode) void assist.checkCode(initialBarcode).then((found) => found && focusPrice())
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])
  const [fields, setFields] = useState<Record<string, string>>({})
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)

  // Pesos: "4.500" = 4500 (punto de miles). Cantidades: "1,5" o "1.5" = 1,5.
  const num = (v: string) => (v.trim() === '' ? undefined : Number(v.replace(/\./g, '').replace(',', '.')))
  const qtyNum = (v: string) => (v.trim() === '' ? undefined : Number(v.replace(',', '.')))
  const price = num(f.price) ?? 0
  const cost = num(f.cost) ?? 0
  const margin = price > 0 && cost > 0 ? Math.round(((price - cost) / price) * 100) : null

  async function save(more: boolean) {
    const errs: Record<string, string> = {}
    if (!f.name.trim()) errs.name = 'escribe el nombre'
    if (!(price > 0)) errs.price = 'escribe el precio de venta'
    if (assist.conflict && !assist.relation) errs.conflict = 'elige si es el mismo producto u otra presentación'
    setFields(errs)
    if (Object.keys(errs).length) return
    setSaving(true)
    setError('')
    try {
      // Directo al servidor (no al buzón sin internet): el producto tiene que existir para venderlo.
      const p = await http<ProductDto>('/products', {
        body: {
          name: f.name.trim(),
          brand: f.brand.trim() || undefined,
          photo: assist.photo ?? undefined,
          unit: f.unit,
          trackStock: true,
          cost: seeCosts ? num(f.cost) : undefined,
          initialStock: qtyNum(f.stock),
          taxName: defaultTax.name,
          taxRate: defaultTax.rate,
          categoryId: f.categoryId ? Number(f.categoryId) : undefined,
          presentations: [{ name: 'Unidad', factor: 1, barcode: f.barcode.trim() || undefined, price, minPrice: 0, isBase: true }],
        },
      })
      reportMasterCreated(p.id, assist.picked?.id, assist.relation)
      if (more && onMore) onMore(p)
      else onCreated(p)
    } catch (e) {
      if (e instanceof ApiError) {
        if (e.status === 0) setError('Sin internet: para crear un producto hace falta conexión.')
        else {
          const fe = e.fields
          const mapped: Record<string, string> = {}
          for (const [k, v] of Object.entries(fe)) {
            if (EXISTING_KEYS.includes(k)) mapped[k] = v
            else if (fe.existingId && (k === 'sku' || k.includes('presentations') || k.includes('barcode'))) continue // lo dice el aviso de abajo
            else if (k === 'name') mapped.name = v
            else if (k.includes('barcode')) mapped.barcode = v
            else if (k.includes('price')) mapped.price = v
            else if (k === 'categoryId') mapped.categoryId = v
            else if (k === 'initialStock') mapped.stock = v
            else if (k === 'cost') mapped.cost = v
            else setError(v)
          }
          setFields(mapped)
          if (!Object.keys(fe).length) setError(e.message)
        }
      } else setError('No se pudo crear el producto')
    } finally {
      setSaving(false)
    }
  }

  const submitOnEnter = (e: React.KeyboardEvent) => {
    if (e.key === 'Enter') {
      e.preventDefault()
      void save(false)
    }
  }

  return (
    <Modal
      open
      onClose={onClose}
      title="Producto rápido"
      footer={
        <>
          {onMore && (
            <Button variant="ghost" className="hidden sm:inline-flex" onClick={() => save(true)} disabled={saving}>
              Guardar y completar ficha
            </Button>
          )}
          <div className="hidden flex-1 sm:block" />
          <Button variant="secondary" className="flex-1 sm:flex-none" onClick={onClose}>
            Cancelar
          </Button>
          <Button className="flex-1 sm:flex-none" icon="bolt" onClick={() => save(false)} loading={saving}>
            {submitLabel}
          </Button>
        </>
      }
    >
      <div className="space-y-3">
        <p className="text-sm text-muted">{suggestions
            ? 'Escanea el código o escribe el nombre: si está en la base de Ecomerxio se llena solo y pones el precio.'
            : 'Escanea el código, escribe el nombre y pon el precio.'}</p>
        {error && <Banner>{error}</Banner>}
        {fields.conflict && <Banner tone="warning">Antes de guardar, {fields.conflict}.</Banner>}
        <ExistingProductNotice
          fields={fields}
          openLabel={onExisting ? 'Abrir ese producto' : 'Usar ese producto'}
          reactivateLabel={onExisting ? 'Activar y editar' : 'Activar y usar'}
          needsPrice={!onExisting}
          onOpen={(p) => (onExisting ? onExisting(p) : onCreated(p))}
        />
        <Field
          label="Código de barras"
          info="Escanéalo con el lector o la cámara. Si no tiene, déjalo vacío."
          value={f.barcode}
          autoFocus={!initialBarcode}
          inputMode="numeric"
          onChange={(e) => setF({ ...f, barcode: e.target.value })}
          onBlur={() => void assist.checkCode(f.barcode)}
          // El lector termina con Enter: busca en el catálogo; si está, pasa al precio; si no, al nombre.
          onKeyDown={(e) => {
            if (e.key === 'Enter') {
              e.preventDefault()
              void assist.checkCode(f.barcode).then((found) => {
                if (found) focusPrice()
                else document.querySelector<HTMLInputElement>('[data-quick-name]')?.focus()
              })
            }
          }}
          error={fields.barcode}
          placeholder="Opcional"
        />
        <MasterNameField
          label="Nombre"
          inputProps={{ 'data-quick-name': true }}
          autoFocus={!!initialBarcode}
          value={f.name}
          onChange={(v) => setF({ ...f, name: v })}
          onPick={(i) => void assist.pickSuggestion(i, f.barcode).then(focusPrice)}
          searchOff={!suggestions}
          onEnter={() => void save(false)}
          error={fields.name}
          placeholder={suggestions ? 'Escribe y elige, ej: tapa azul, atún, arroz diana' : 'Ej: Arroz Diana 500 g'}
        />
        <MasterNotices
          assist={assist}
          existingLabel={onExisting ? 'Abrir ese producto' : 'Usar ese producto'}
          onUseExisting={async (id) => {
            try {
              const p = await http<ProductDto>(`/products/${id}`)
              if (onExisting) onExisting(p)
              else onCreated(p)
            } catch {
              setError('No se pudo abrir el producto')
            }
          }}
        />
        <div className="grid grid-cols-2 gap-3">
          <Field label="Precio de venta" data-quick-price inputMode="numeric" value={f.price} onChange={(e) => setF({ ...f, price: e.target.value })} onKeyDown={submitOnEnter} error={fields.price} placeholder="$" />
          {seeCosts ? (
            <Field
              label="Costo (opcional)"
              inputMode="numeric"
              value={f.cost}
              onChange={(e) => setF({ ...f, cost: e.target.value })}
              onKeyDown={submitOnEnter}
              error={fields.cost}
              hint={margin !== null ? `Ganas ${money(price - cost)} (${margin} %)` : 'Lo que te costó cada uno'}
            />
          ) : (
            <span />
          )}
          <Field
            label="Cuántos hay"
            inputMode="decimal"
            value={f.stock}
            onChange={(e) => setF({ ...f, stock: e.target.value })}
            onKeyDown={submitOnEnter}
            error={fields.stock}
            hint="Vacío = 0"
          />
          <SelectField label="Se vende por" value={f.unit} onChange={(e) => setF({ ...f, unit: e.target.value })}>
            {Object.entries(UNIT_LABELS).map(([k, v]) => (
              <option key={k} value={k}>
                {v}
              </option>
            ))}
          </SelectField>
        </div>
        <CategoryPicker categories={cats} value={f.categoryId} onChange={(id) => setF({ ...f, categoryId: id })} error={fields.categoryId} />
        {assist.picked && <p className="text-[10px] text-slate-400">{ATTRIBUTION}</p>}
      </div>
    </Modal>
  )
}
