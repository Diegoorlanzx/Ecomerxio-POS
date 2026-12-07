import { useState } from 'react'
import { Banner, Button } from '../../components/ui'
import { api, ApiError } from '../../lib/api'
import type { ProductDto } from '../../lib/posTypes'

/** Claves extra que manda el servidor cuando el SKU o el código de barras ya los tiene otro producto. */
export const EXISTING_KEYS = ['existingId', 'existingStatus', 'existingName']

/**
 * Al crear un producto cuyo SKU o código ya tiene otro: si ese otro está descontinuado (p. ej. vino de un paquete
 * inicial sin precio) se ofrece activarlo y abrirlo para editar, en vez de crear uno repetido.
 */
export function ExistingProductNotice({
  fields,
  onOpen,
  openLabel = 'Abrir ese producto',
  reactivateLabel = 'Activar y editar',
  needsPrice = false,
}: {
  fields: Record<string, string>
  onOpen: (p: ProductDto) => void
  openLabel?: string
  reactivateLabel?: string
  /** En la caja: no se activa un producto sin precio (se vendería en $0). */
  needsPrice?: boolean
}) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const id = Number(fields.existingId)
  if (!id) return null
  const discontinued = fields.existingStatus === 'DISCONTINUED'
  const name = fields.existingName ? `«${fields.existingName}»` : 'Ese producto'

  async function go() {
    setBusy(true)
    setError('')
    try {
      let p = await api<ProductDto>(`/products/${id}`)
      if (discontinued) {
        const base = p.presentations.find((x) => x.isBase) ?? p.presentations[0]
        if (needsPrice && !(Number(base?.price) > 0)) {
          setError('Ese producto no tiene precio. Actívalo y ponle precio en Inventario → Descontinuados.')
          return
        }
        p = await api<ProductDto>(`/products/${id}/status`, { body: { status: 'ACTIVE' } })
      }
      onOpen(p)
    } catch (e) {
      setError(e instanceof ApiError && e.status === 0 ? 'Sin internet: inténtalo cuando vuelva la conexión.' : 'No se pudo abrir el producto')
    } finally {
      setBusy(false)
    }
  }

  return (
    <Banner tone="warning">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span>
          {discontinued
            ? `${name} ya existe pero está descontinuado. Puedes activarlo y seguir con él en vez de crear uno repetido.`
            : `${name} ya existe en tu inventario.`}
        </span>
        <Button size="sm" icon={discontinued ? 'check_circle' : 'open_in_new'} onClick={go} disabled={busy}>
          {busy ? 'Abriendo…' : discontinued ? reactivateLabel : openLabel}
        </Button>
      </div>
      {error && <p className="mt-1 text-xs">{error}</p>}
    </Banner>
  )
}
