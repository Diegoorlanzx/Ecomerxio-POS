import { useRef, useState } from 'react'
import { Banner, Button, Field, Icon, Modal, SelectField, useToast } from '../../components/ui'
import { api, apiBlob, ApiError } from '../../lib/api'
import { download } from '../../lib/format'
import { UNIT_LABELS, type Category } from '../../lib/posTypes'
import { CategoryPicker } from '../../components/CategoryPicker'

/** El archivo en base64 (sin el prefijo "data:…;base64,"). */
function toBase64(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(String(reader.result).split(',')[1] ?? '')
    reader.onerror = () => reject(reader.error)
    reader.readAsDataURL(file)
  })
}

/** Importar/exportar el catálogo en Excel (.xlsx); también acepta CSV. */
export function ImportModal({ onClose, onDone }: { onClose: () => void; onDone: () => void }) {
  const fileRef = useRef<HTMLInputElement>(null)
  const [file, setFile] = useState<File | null>(null)
  const [result, setResult] = useState<{ created: number; updated: number; errors: string[]; warnings?: string[] } | null>(null)
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)

  async function run() {
    if (!file) return
    setLoading(true)
    setError('')
    try {
      const isExcel = /\.xlsx$/i.test(file.name)
      const body = isExcel ? { xlsx: await toBase64(file) } : { csv: await file.text() }
      const r = await api<{ created: number; updated: number; errors: string[]; warnings?: string[] }>('/products/import', { body })
      setResult(r)
      onDone()
    } catch (e) {
      setError(e instanceof ApiError ? e.message : 'No se pudo importar')
    } finally {
      setLoading(false)
    }
  }

  return (
    <Modal open onClose={onClose} title="Importar y exportar productos">
      <div className="space-y-4">
        <div className="grid grid-cols-2 gap-2">
          <Button variant="secondary" icon="download" onClick={async () => download('plantilla-productos.xlsx', await apiBlob('/products/import-template'))}>
            Plantilla
          </Button>
          <Button variant="secondary" icon="table_view" onClick={async () => download(`productos-${new Date().toISOString().slice(0, 10)}.xlsx`, await apiBlob('/products/export'))}>
            Exportar todo
          </Button>
        </div>
        <p className="text-sm text-muted">
          Llena la plantilla en Excel y súbela tal cual (también sirve un CSV). Si el SKU ya existe se actualiza; si no, se crea. Las filas con error no afectan las demás.
        </p>
        <button
          type="button"
          onClick={() => fileRef.current?.click()}
          className="flex w-full flex-col items-center rounded-2xl border-2 border-dashed border-line px-4 py-8 text-muted hover:border-primary hover:text-primary"
        >
          <Icon name="upload_file" className="text-[36px]" />
          <span className="mt-2 text-sm font-semibold">{file ? file.name : 'Elegir archivo de Excel o CSV'}</span>
        </button>
        <input
          ref={fileRef}
          type="file"
          accept=".xlsx,.csv,text/csv,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
          hidden onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
        {error && <Banner>{error}</Banner>}
        {result && (
          <div className="space-y-2">
            <Banner tone="success">
              {result.created} creados · {result.updated} actualizados
              {result.errors.length ? ` · ${result.errors.length} con error` : ''}
            </Banner>
            {result.errors.length > 0 && (
              <ul className="max-h-48 space-y-1 overflow-y-auto rounded-xl bg-danger-soft p-3 text-xs text-danger-ink">
                {result.errors.map((e) => (
                  <li key={e}>{e}</li>
                ))}
              </ul>
            )}
            {!!result.warnings?.length && (
              <>
                <Banner tone="warning">
                  {result.warnings.length === 1 ? '1 producto quedó' : `${result.warnings.length} productos quedaron`} sin precio de venta: ponlo en
                  Inventario antes de venderlos.
                </Banner>
                <ul className="max-h-48 space-y-1 overflow-y-auto rounded-xl bg-warning-soft p-3 text-xs">
                  {result.warnings.map((w) => (
                    <li key={w}>{w}</li>
                  ))}
                </ul>
              </>
            )}
          </div>
        )}
        <Button className="w-full" icon="upload" onClick={run} loading={loading} disabled={!file}>
          Importar
        </Button>
      </div>
    </Modal>
  )
}

export function CategoriesModal({ categories, onClose, onChanged }: { categories: Category[]; onClose: () => void; onChanged: () => void }) {
  const toast = useToast()
  const [editing, setEditing] = useState<Category | null>(null)
  const [name, setName] = useState('')
  const [parentId, setParentId] = useState('')
  const [fields, setFields] = useState<Record<string, string>>({})
  const [error, setError] = useState('')
  // Varias a la vez: elegir, y luego pasarlas a principales, unirlas en una o borrar las vacías.
  const [picked, setPicked] = useState<Set<number>>(new Set())
  const [bulkAction, setBulkAction] = useState<'' | 'PRINCIPAL' | 'UNIR' | 'ELIMINAR'>('')
  const [targetId, setTargetId] = useState('')
  const [busy, setBusy] = useState(false)
  const [skipped, setSkipped] = useState<string[]>([])
  const parents = categories.filter((c) => !c.parentId)
  const subs = categories.filter((c) => c.parentId)

  function edit(c: Category | null) {
    setEditing(c)
    setName(c?.name ?? '')
    setParentId(c?.parentId ? String(c.parentId) : '')
    setFields({})
    setError('')
  }

  async function save() {
    setFields({})
    setError('')
    try {
      const body = { name, parentId: parentId ? Number(parentId) : undefined }
      if (editing) await api(`/categories/${editing.id}`, { method: 'PUT', body })
      else await api('/categories', { body })
      toast(editing ? 'Categoría actualizada' : 'Categoría creada')
      edit(null)
      onChanged()
    } catch (e) {
      if (e instanceof ApiError) {
        setFields(e.fields)
        if (!Object.keys(e.fields).length) setError(e.message)
      }
    }
  }

  async function remove(c: Category) {
    try {
      await api(`/categories/${c.id}`, { method: 'DELETE' })
      toast('Categoría eliminada')
      onChanged()
    } catch (e) {
      toast(e instanceof ApiError ? e.message : 'No se pudo eliminar', 'danger')
    }
  }

  async function runBulk(action: 'PRINCIPAL' | 'UNIR' | 'ELIMINAR', ids: number[]) {
    setBusy(true)
    setError('')
    setSkipped([])
    try {
      const r = await api<{ changed: number; moved: number; skipped: string[] }>('/categories/bulk', {
        body: { categoryIds: ids, action, targetId: action === 'UNIR' ? Number(targetId) : undefined },
      })
      const one = r.changed === 1
      const label =
        action === 'PRINCIPAL' ? (one ? 'pasó a principal' : 'pasaron a principales') : action === 'UNIR' ? (one ? 'se unió' : 'se unieron') : one ? 'se eliminó' : 'se eliminaron'
      toast(`${r.changed} ${one ? 'categoría' : 'categorías'} ${label}${r.moved ? ` · ${r.moved} ${r.moved === 1 ? 'producto movido' : 'productos movidos'}` : ''}`)
      setSkipped(r.skipped ?? [])
      setPicked(new Set())
      setBulkAction('')
      setTargetId('')
      onChanged()
    } catch (e) {
      setError(e instanceof ApiError ? Object.values(e.fields)[0] ?? e.message : 'No se pudo aplicar')
    } finally {
      setBusy(false)
    }
  }

  function toggle(id: number) {
    setPicked((s) => {
      const n = new Set(s)
      if (n.has(id)) n.delete(id)
      else n.add(id)
      return n
    })
  }

  const pickedList = [...picked]
  const canApply = bulkAction !== '' && pickedList.length > 0 && (bulkAction !== 'UNIR' || !!targetId)

  return (
    <Modal open onClose={onClose} title="Categorías" wide>
      <div className="space-y-4">
        <div className="space-y-3 rounded-xl border border-line p-3">
          <div className="text-sm font-semibold">{editing ? `Editar ${editing.name}` : 'Nueva categoría'}</div>
          {error && !picked.size && <Banner>{error}</Banner>}
          <Field label="Nombre" value={name} onChange={(e) => setName(e.target.value)} error={fields.name} />
          <SelectField label="Dentro de (para subcategoría)" value={parentId} onChange={(e) => setParentId(e.target.value)} error={fields.parentId}>
            <option value="">Ninguna (categoría principal)</option>
            {parents
              .filter((p) => p.id !== editing?.id)
              .map((p) => (
                <option key={p.id} value={p.id}>
                  {p.name}
                </option>
              ))}
          </SelectField>
          <div className="flex gap-2">
            {editing && (
              <Button variant="secondary" onClick={() => edit(null)}>
                Cancelar
              </Button>
            )}
            <Button className="flex-1" onClick={save} disabled={!name.trim()}>
              {editing ? 'Guardar' : 'Crear'}
            </Button>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-2 text-xs">
          <span className="text-muted">Elige varias con la casilla para cambiarlas juntas.</span>
          <span className="flex-1" />
          {subs.length > 0 && (
            <button type="button" className="font-semibold text-primary" onClick={() => setPicked(new Set(subs.map((c) => c.id)))}>
              Elegir todas las subcategorías ({subs.length})
            </button>
          )}
          {picked.size > 0 && (
            <button type="button" className="font-semibold text-muted" onClick={() => setPicked(new Set())}>
              Quitar selección
            </button>
          )}
        </div>

        {picked.size > 0 && (
          <div className="space-y-3 rounded-xl border border-primary/30 bg-primary-tint/40 p-3">
            <div className="text-sm font-semibold">
              {picked.size} {picked.size === 1 ? 'categoría elegida' : 'categorías elegidas'}
            </div>
            {error && <Banner>{error}</Banner>}
            <SelectField label="¿Qué hacer con ellas?" value={bulkAction} onChange={(e) => setBulkAction(e.target.value as typeof bulkAction)}>
              <option value="">Elige una acción</option>
              <option value="PRINCIPAL">Convertirlas en categorías principales</option>
              <option value="UNIR">Unirlas en una sola (mover sus productos)</option>
              <option value="ELIMINAR">Eliminarlas (solo las que están vacías)</option>
            </SelectField>
            {bulkAction === 'PRINCIPAL' && (
              <p className="text-xs text-muted">Las subcategorías quedan como categorías principales con sus productos. Si ya existe una principal con el mismo nombre, se juntan en ella.</p>
            )}
            {bulkAction === 'UNIR' && (
              <>
                <SelectField label="Unirlas en" value={targetId} onChange={(e) => setTargetId(e.target.value)}>
                  <option value="">Elige la categoría que queda</option>
                  {parents.map((p) => (
                    <optgroup key={p.id} label={p.name}>
                      <option value={p.id}>{p.name}</option>
                      {categories
                        .filter((c) => c.parentId === p.id)
                        .map((c) => (
                          <option key={c.id} value={c.id}>
                            {p.name} › {c.name}
                          </option>
                        ))}
                    </optgroup>
                  ))}
                </SelectField>
                <p className="text-xs text-muted">Los productos de las elegidas (y de sus subcategorías) pasan a esa categoría, y las elegidas se borran.</p>
              </>
            )}
            {bulkAction === 'ELIMINAR' && <p className="text-xs text-muted">Las que tienen productos o subcategorías no se borran: primero únelas en otra.</p>}
            <Button className="w-full" disabled={!canApply} loading={busy} onClick={() => bulkAction && void runBulk(bulkAction, pickedList)}>
              Aplicar
            </Button>
          </div>
        )}
        {skipped.length > 0 && (
          <Banner tone="warning">
            <div>
              No se cambiaron:
              <ul className="mt-1 list-disc pl-5">
                {skipped.map((s) => (
                  <li key={s}>{s}</li>
                ))}
              </ul>
            </div>
          </Banner>
        )}

        <div className="divide-y divide-line-soft rounded-xl border border-line">
          {parents.length === 0 && <p className="p-4 text-sm text-muted">Aún no hay categorías.</p>}
          {parents.map((p) => (
            <div key={p.id}>
              <CatRow c={p} picked={picked.has(p.id)} onPick={() => toggle(p.id)} onEdit={() => edit(p)} onDelete={() => remove(p)} />
              {categories
                .filter((c) => c.parentId === p.id)
                .map((c) => (
                  <CatRow
                    key={c.id}
                    c={c}
                    sub
                    picked={picked.has(c.id)}
                    onPick={() => toggle(c.id)}
                    onEdit={() => edit(c)}
                    onDelete={() => remove(c)}
                    onPromote={busy ? undefined : () => void runBulk('PRINCIPAL', [c.id])}
                  />
                ))}
            </div>
          ))}
        </div>
      </div>
    </Modal>
  )
}

function CatRow({
  c,
  sub,
  picked,
  onPick,
  onEdit,
  onDelete,
  onPromote,
}: {
  c: Category
  sub?: boolean
  picked: boolean
  onPick: () => void
  onEdit: () => void
  onDelete: () => void
  onPromote?: () => void
}) {
  return (
    <div className={`flex items-center gap-2 py-2 pr-2 ${sub ? 'pl-8' : 'pl-3'}`}>
      <input type="checkbox" checked={picked} onChange={onPick} aria-label={`Elegir ${c.name}`} className="h-4 w-4 accent-primary" />
      {sub && <Icon name="subdirectory_arrow_right" className="text-[18px] text-muted" />}
      <span className="flex-1 text-sm font-medium">{c.name}</span>
      <span className="num text-xs text-muted">{c.productCount}</span>
      {sub && onPromote && (
        <button
          onClick={onPromote}
          aria-label={`Convertir ${c.name} en categoría principal`}
          title="Convertir en categoría principal"
          className="flex h-9 items-center gap-1 rounded-lg px-2 text-xs font-semibold text-primary hover:bg-primary-tint"
        >
          <Icon name="north_west" className="text-[16px]" />
          <span className="hidden sm:inline">Hacer principal</span>
        </button>
      )}
      <button onClick={onEdit} aria-label={`Editar ${c.name}`} className="flex h-9 w-9 items-center justify-center rounded-lg text-muted hover:bg-line-soft">
        <Icon name="edit" className="text-[18px]" />
      </button>
      <button onClick={onDelete} aria-label={`Eliminar ${c.name}`} className="flex h-9 w-9 items-center justify-center rounded-lg text-muted hover:bg-danger-soft hover:text-danger-ink">
        <Icon name="delete" className="text-[18px]" />
      </button>
    </div>
  )
}

/** Cambios sobre varios productos seleccionados. */
export function BulkModal({ ids, categories, onClose, onDone }: { ids: number[]; categories: Category[]; onClose: () => void; onDone: () => void }) {
  const [action, setAction] = useState('PRECIO_PORCENTAJE')
  const [value, setValue] = useState('')
  const [roundTo, setRoundTo] = useState('50')
  const [categoryId, setCategoryId] = useState('')
  const [status, setStatus] = useState('ACTIVE')
  const [unit, setUnit] = useState('UNIDAD')
  const [reason, setReason] = useState('')
  // Productos que no se pudieron cambiar (p. ej. con serial no pueden pasar a kilos): se muestran antes de cerrar.
  const [skipped, setSkipped] = useState<string[] | null>(null)
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)

  async function run() {
    setLoading(true)
    setError('')
    try {
      const r = await api<{ updated: number; skipped?: string[] }>('/products/bulk', {
        body: {
          productIds: ids,
          action,
          value: value ? Number(value.replace(',', '.')) : undefined,
          roundTo: action.startsWith('PRECIO') ? Number(roundTo) : undefined,
          categoryId: categoryId ? Number(categoryId) : undefined,
          status,
          unit: action === 'UNIDAD' ? unit : undefined,
          reason: reason || undefined,
        },
      })
      if (r?.skipped?.length) setSkipped(r.skipped)
      else onDone()
    } catch (e) {
      setError(e instanceof ApiError ? Object.values(e.fields)[0] ?? e.message : 'No se pudo aplicar')
    } finally {
      setLoading(false)
    }
  }

  const needsValue = ['PRECIO_PORCENTAJE', 'PRECIO_FIJO', 'STOCK_MINIMO', 'STOCK_MAXIMO', 'IMPUESTO'].includes(action)
  return (
    <Modal
      open
      onClose={onClose}
      title={`Cambiar ${ids.length} ${ids.length === 1 ? 'producto' : 'productos'}`}
      footer={
        skipped ? (
          <Button className="flex-1" onClick={onDone}>
            Listo
          </Button>
        ) : (
          <>
            <Button variant="secondary" className="flex-1" onClick={onClose}>
              Cancelar
            </Button>
            <Button className="flex-1" onClick={run} loading={loading}>
              Aplicar
            </Button>
          </>
        )
      }
    >
      {skipped ? (
        <div className="space-y-2">
          <Banner tone="warning">
            Se aplicó a los demás productos, pero {skipped.length === 1 ? 'este no se pudo cambiar' : `estos ${skipped.length} no se pudieron cambiar`}:
          </Banner>
          <ul className="list-disc space-y-1 pl-5 text-sm">
            {skipped.map((x) => (
              <li key={x}>{x}</li>
            ))}
          </ul>
        </div>
      ) : (
      <div className="space-y-3">
        {error && <Banner>{error}</Banner>}
        <SelectField label="¿Qué quieres cambiar?" value={action} onChange={(e) => setAction(e.target.value)}>
          <option value="PRECIO_PORCENTAJE">Subir o bajar precios (%)</option>
          <option value="PRECIO_FIJO">Fijar el precio de la unidad</option>
          <option value="STOCK_MINIMO">Stock mínimo</option>
          <option value="STOCK_MAXIMO">Stock máximo</option>
          <option value="IMPUESTO">Tarifa de impuesto (%)</option>
          <option value="CATEGORIA">Mover a una categoría</option>
          <option value="UNIDAD">Unidad de medida (unidad, kilo, litro…)</option>
          <option value="ESTADO">Activar o descontinuar</option>
          <option value="REVISADO">Marcar como revisados (del catálogo)</option>
        </SelectField>
        {needsValue && (
          <Field
            label={action === 'PRECIO_PORCENTAJE' ? 'Porcentaje (negativo para bajar)' : 'Valor'}
            inputMode="decimal"
            value={value}
            onChange={(e) => setValue(e.target.value)}
            placeholder={action === 'PRECIO_PORCENTAJE' ? 'Ej: 8 o -5' : ''}
          />
        )}
        {action.startsWith('PRECIO') && (
          <SelectField label="Redondear a" value={roundTo} onChange={(e) => setRoundTo(e.target.value)}>
            <option value="1">Sin redondeo</option>
            <option value="50">$50</option>
            <option value="100">$100</option>
            <option value="500">$500</option>
            <option value="1000">$1.000</option>
          </SelectField>
        )}
        {action === 'CATEGORIA' && <CategoryPicker categories={categories} value={categoryId} onChange={setCategoryId} />}
        {action === 'UNIDAD' && (
          <SelectField
            label="Se venden por"
            value={unit}
            onChange={(e) => setUnit(e.target.value)}
            hint="Solo cambia cómo se cuentan (las existencias quedan con el mismo número). Las variantes toman la de su producto principal."
          >
            {Object.entries(UNIT_LABELS).map(([k, v]) => (
              <option key={k} value={k}>
                {v}
              </option>
            ))}
          </SelectField>
        )}
        {action === 'REVISADO' && (
          <p className="text-sm text-muted">Salen del filtro «Del catálogo por revisar». No cambia nada más del producto.</p>
        )}
        {action === 'ESTADO' && (
          <SelectField label="Estado" value={status} onChange={(e) => setStatus(e.target.value)}>
            <option value="ACTIVE">Activo</option>
            <option value="DISCONTINUED">Descontinuado</option>
          </SelectField>
        )}
        <Field label="Motivo (opcional)" value={reason} onChange={(e) => setReason(e.target.value)} />
      </div>
      )}
    </Modal>
  )
}
