import { useCallback, useEffect, useState } from 'react'
import { http as api, ApiError } from '../http'
import type { Category, PosProduct, PosStock, Promotion, ShiftSummary, StoreSettings } from '../posTypes'
import { kvGet, kvSet, queueAll } from './idb'
import { getLocalShift, saveLocalShift } from './localShift'

export interface PosData {
  catalog: PosProduct[]
  categories: Category[]
  promotions: Promotion[]
  settings: StoreSettings
  shift: ShiftSummary | null
  savedAt: string
}

/** Copia del catálogo en el equipo con la versión que tenía al bajarlo. */
interface CatalogCopy {
  version: number
  catalog: PosProduct[]
}

/**
 * Catálogo de la caja sin volver a bajarlo si no cambió: pregunta la versión (un número) y, si es la de la copia del
 * equipo, solo pide las existencias. La versión la sube la base cuando cambia algo que la caja muestra (nombre, precio,
 * código, foto…), no con ventas ni movimientos de inventario. Lo usan la caja y los ajustes de restaurante.
 */
export async function fetchPosCatalog(tenantId: number): Promise<PosProduct[]> {
  const copyKey = `pos-catalog-${tenantId}`
  const { version } = await api<{ version: number }>('/pos/catalog/version')
  const copy = await kvGet<CatalogCopy>(copyKey)
  if (copy && copy.version === version) {
    const stock = await api<PosStock[]>('/pos/stock')
    const byId = new Map(stock.map((s) => [s.id, s]))
    return copy.catalog.map((p) => {
      const s = byId.get(p.id)
      return s ? { ...p, stock: s.stock, stockStatus: s.stockStatus } : p
    })
  }
  // Se guarda con la versión leída ANTES de bajarlo: si cambió en medio, la próxima vez no coincide y se vuelve a bajar.
  const catalog = await api<PosProduct[]>('/pos/catalog')
  void kvSet(copyKey, { version, catalog } satisfies CatalogCopy)
  return catalog
}

/**
 * Datos de la caja: se bajan del servidor y se guardan en el equipo; sin internet se usa la copia
 * guardada (catálogo, promociones, ajustes y el turno abierto).
 */
export function usePosData(tenantId: number | undefined, userId?: number) {
  const [data, setData] = useState<PosData | null>(null)
  const [fromCache, setFromCache] = useState(false)
  const [error, setError] = useState('')
  const key = `pos-data-${tenantId}`

  const load = useCallback(async () => {
    if (!tenantId) return
    try {
      const [catalog, categories, promotions, settings, shift] = await Promise.all([
        fetchPosCatalog(tenantId),
        api<Category[]>('/categories'),
        api<Promotion[]>('/pos/promotions?onlyActive=true'),
        api<StoreSettings>('/settings/pos'),
        api<ShiftSummary | undefined>('/shifts/current'),
      ])
      // Con cosas sin enviar en el buzón, el turno del servidor está atrasado: vale el de este equipo.
      const waiting = (await queueAll<{ tenantId: number; status: string }>()).some((i) => i.tenantId === tenantId && i.status !== 'ERROR')
      let current = shift ?? null
      if (userId) {
        if (waiting) current = (await getLocalShift(tenantId, userId)) ?? current
        else await saveLocalShift(tenantId, userId, current)
      }
      const d: PosData = { catalog, categories, promotions, settings, shift: current, savedAt: new Date().toISOString() }
      setData(d)
      setFromCache(false)
      setError('')
      void kvSet(key, d)
    } catch (e) {
      if (e instanceof ApiError && e.status === 0) {
        const cached = await kvGet<PosData>(key)
        if (cached) {
          // El turno puede haberse abierto o movido sin internet después de guardar la copia.
          if (userId) {
            const local = await getLocalShift(tenantId, userId)
            cached.shift = local && local.status === 'OPEN' ? local : null
          }
          setData(cached)
          setFromCache(true)
          return
        }
        setError('Sin conexión y sin una copia del catálogo en este equipo. Conéctate una vez para descargarla.')
      } else {
        setError(e instanceof Error ? e.message : 'No se pudo cargar la caja')
      }
    }
  }, [tenantId, userId, key])

  useEffect(() => {
    void load()
  }, [load])

  /** Descuenta del stock local lo vendido sin internet (para que la pantalla no muestre de más), y el cupo de las promociones. */
  const consumeLocal = useCallback(
    (items: { productId: number; baseQty: number }[], promoUses?: Map<number, number>) => {
      setData((d) => {
        if (!d) return d
        const next = {
          ...d,
          catalog: d.catalog.map((p) => {
            const used = items.filter((i) => i.productId === p.id).reduce((s, i) => s + i.baseQty, 0)
            return used ? { ...p, stock: p.stock - used } : p
          }),
          promotions: d.promotions.map((p) => {
            const n = promoUses?.get(p.id)
            return n ? { ...p, usedCount: Number(p.usedCount ?? 0) + n } : p
          }),
        }
        void kvSet(key, next)
        return next
      })
    },
    [key],
  )

  /**
   * Después de vender: solo existencias, promociones y turno. El catálogo completo (nombres, precios, fotos) no cambia
   * con una venta; bajarlo entero tras cada venta era casi todo el tráfico de la base. Si falla, se hace la carga completa.
   */
  const refreshStock = useCallback(async () => {
    if (!tenantId) return
    try {
      const [stock, promotions, shift] = await Promise.all([
        api<PosStock[]>('/pos/stock'),
        api<Promotion[]>('/pos/promotions?onlyActive=true'),
        api<ShiftSummary | undefined>('/shifts/current'),
      ])
      const waiting = (await queueAll<{ tenantId: number; status: string }>()).some((i) => i.tenantId === tenantId && i.status !== 'ERROR')
      let current = shift ?? null
      if (userId) {
        if (waiting) current = (await getLocalShift(tenantId, userId)) ?? current
        else await saveLocalShift(tenantId, userId, current)
      }
      const byId = new Map(stock.map((s) => [s.id, s]))
      setData((d) => {
        if (!d) return d
        const next: PosData = {
          ...d,
          catalog: d.catalog.map((p) => {
            const s = byId.get(p.id)
            return s ? { ...p, stock: s.stock, stockStatus: s.stockStatus } : p
          }),
          promotions,
          shift: current,
          savedAt: new Date().toISOString(),
        }
        void kvSet(key, next)
        return next
      })
      setFromCache(false)
    } catch (e) {
      // Sin internet se queda lo que hay (consumeLocal ya descontó lo vendido); otro error: carga completa.
      if (!(e instanceof ApiError && e.status === 0)) await load()
    }
  }, [tenantId, userId, key, load])

  return { data, fromCache, error, reload: load, refreshStock, consumeLocal }
}
