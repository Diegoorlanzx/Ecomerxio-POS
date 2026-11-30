/**
 * Catálogo maestro de productos (docs/PLAN_CATALOGO_MAESTRO.md): autollenar "Nuevo producto" al escanear un código
 * o al escribir el nombre. Con internet pregunta al servidor; sin internet usa la copia guardada en el equipo
 * (Fase 8), que se actualiza sola como máximo una vez al día. Nunca maneja precios.
 */
import { http, ApiError } from './http'
import { kvGet, kvSet } from './offline/idb'
import { fold } from './search'

export interface MasterItem {
  /** null = sugerencia de Open Food Facts que aún no está en la base (se guarda al elegirla). */
  id: number | null
  barcode?: string | null
  internalCode?: string | null
  /** REAL / PENDIENTE (falta escanear el código) / INTERNO (código corto de fruver, carnes, sueltos) */
  codeType: 'REAL' | 'PENDIENTE' | 'INTERNO'
  name: string
  displayName: string
  brand?: string | null
  quantity?: string | null
  unit: string
  /** "Lácteos" o "Licores: Cervezas" */
  category?: string | null
  source?: string
  /** EN_REVISION = lo aportó esta tienda y aún no está aprobado para todos; OPEN_FOOD_FACTS = viene de la búsqueda en Open Food Facts. */
  status?: string
  inStoreProductId?: number | null
  inStoreName?: string | null
}

export const ATTRIBUTION = 'Datos de productos: Open Food Facts y colaboradores (ODbL) y tiendas de Ecomerxio'

const SNAP_KEY = 'master-catalog:snapshot'
const SNAP_CHECK_KEY = 'master-catalog:checked'

interface Snapshot {
  version: string
  fields: string[]
  rows: unknown[][]
}

let memory: MasterItem[] | null = null

function fromRow(fields: string[], row: unknown[]): MasterItem {
  const o: Record<string, unknown> = {}
  fields.forEach((f, i) => (o[f] = row[i]))
  const internal = o.internalCode as string | null
  return {
    id: o.id as number,
    barcode: o.barcode as string | null,
    internalCode: internal,
    codeType: o.barcode ? 'REAL' : internal ? 'INTERNO' : 'PENDIENTE',
    name: o.displayName as string,
    displayName: o.displayName as string,
    brand: o.brand as string | null,
    quantity: o.quantity as string | null,
    unit: (o.unit as string) || 'UNIDAD',
    category: o.category as string | null,
  }
}

async function offlineList(): Promise<MasterItem[]> {
  if (memory) return memory
  const snap = await kvGet<Snapshot>(SNAP_KEY)
  memory = snap ? snap.rows.map((r) => fromRow(snap.fields, r)) : []
  return memory
}

/** Baja la copia para usar sin internet si no se revisó hoy (unos 700 KB comprimidos). No falla nunca. */
export async function syncMasterSnapshot(force = false): Promise<void> {
  try {
    const last = await kvGet<string>(SNAP_CHECK_KEY)
    const today = new Date().toISOString().slice(0, 10)
    if (!force && last === today) return
    const snap = await http<Snapshot>('/master-catalog/snapshot')
    const prev = await kvGet<Snapshot>(SNAP_KEY)
    if (!prev || prev.version !== snap.version) {
      await kvSet(SNAP_KEY, snap)
      memory = null
    }
    await kvSet(SNAP_CHECK_KEY, today)
  } catch {
    /* sin internet o sin permiso: se queda la copia anterior */
  }
}

const isOffline = (e: unknown) => e instanceof ApiError && e.status === 0

/** Busca un código. null = no está (o no hay forma de saberlo). */
export async function lookupMasterCode(code: string): Promise<MasterItem | null> {
  const c = code.trim()
  if (!c) return null
  try {
    return await http<MasterItem>(`/master-catalog/code/${encodeURIComponent(c)}`)
  } catch (e) {
    if (!isOffline(e)) return null
    const list = await offlineList()
    return list.find((i) => i.barcode === c || i.internalCode === c) ?? null
  }
}

/** Sugerencias para el campo Nombre (desde 2 letras). */
export async function searchMaster(q: string, limit = 8): Promise<MasterItem[]> {
  const term = q.trim()
  if (term.length < 2) return []
  try {
    return await http<MasterItem[]>(`/master-catalog/search?q=${encodeURIComponent(term)}&limit=${limit}`)
  } catch (e) {
    if (!isOffline(e)) return []
    // Sin internet: todas las palabras deben aparecer; primero lo que empieza con lo escrito.
    const toks = fold(term).split(/\s+/).filter((t) => t.length >= 2)
    if (!toks.length) return []
    const f = fold(term)
    const hits = (await offlineList()).filter((i) => {
      const n = fold(i.displayName)
      return toks.every((t) => (t.length >= 3 ? n.includes(t) : n.startsWith(t) || n.includes(' ' + t)))
    })
    return hits.sort((a, b) => Number(!fold(a.displayName).startsWith(f)) - Number(!fold(b.displayName).startsWith(f))).slice(0, limit)
  }
}

/** Busca o crea en la tienda la categoría del catálogo ("Licores: Cervezas" → Licores › Cervezas). */
export async function resolveMasterCategory(path: string): Promise<{ id: number; name: string } | null> {
  try {
    return await http<{ id: number; name: string }>('/master-catalog/category', { body: { path } })
  } catch {
    return null
  }
}

/**
 * Avisa que se creó un producto desde la ventana de crear producto. Alimenta la base compartida (sin precios) y la
 * métrica de autollenado. Nunca bloquea ni muestra errores.
 */
export function reportMasterCreated(productId: number, masterId?: number | null, relation?: 'MISMO' | 'OTRA' | null) {
  void http('/master-catalog/created', { body: { productId, masterId: masterId ?? undefined, relation: relation ?? undefined } }).catch(() => {})
}

/** Fase 6: la tienda acepta compartir la foto de su producto con la base (solo si la base no tiene foto de ese código). */
export async function shareMasterPhoto(productId: number): Promise<boolean> {
  try {
    return (await http<{ shared: boolean }>('/master-catalog/photo-share', { body: { productId } })).shared
  } catch {
    return false
  }
}

/** Foto sugerida (Open Food Facts) como data URL, o null. */
export async function fetchMasterPhoto(barcode: string): Promise<{ dataUrl: string; credit: string } | null> {
  try {
    return await http<{ dataUrl: string; credit: string }>(`/master-catalog/photo/${encodeURIComponent(barcode)}`)
  } catch {
    return null
  }
}

/** Unidades del catálogo que el POS conoce (ATADO u otras quedan como UNIDAD). */
export function masterUnit(u?: string | null): string {
  return u && ['UNIDAD', 'KILOGRAMO', 'GRAMO', 'LITRO', 'MILILITRO', 'METRO', 'LIBRA'].includes(u) ? u : 'UNIDAD'
}

export function codeTypeLabel(i: MasterItem): string | null {
  if (i.codeType === 'PENDIENTE') return 'Código por escanear'
  if (i.codeType === 'INTERNO') return `Código corto ${i.internalCode}`
  return null
}

export const categoryLabel = (c?: string | null) => (c ? c.replace(/:\s*/, ' › ') : '')
