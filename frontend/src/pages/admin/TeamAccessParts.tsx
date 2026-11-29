import { useCallback, useEffect, useState } from 'react'
import { Banner, Button, Card, Field, Icon, Modal, SelectField, useToast } from '../../components/ui'
import { api, ApiError } from '../../lib/api'
import { relative } from '../../lib/format'
import { clearPinDevice, getPinDevice, setPinDevice } from '../../lib/pinDevice'
import { useAuth } from '../../lib/auth'
import type { RoleDto, UserDto } from '../../lib/types'

/** PIN de 4 números al azar que no sea obvio (como lo exige el servidor). */
export function randomPin(): string {
  for (;;) {
    const p = String(Math.floor(Math.random() * 10000)).padStart(4, '0')
    if (new Set(p).size > 1 && !'0123456789'.includes(p) && !'9876543210'.includes(p)) return p
  }
}

/**
 * Alta rápida: varias personas con el mismo rol (3 meseros, 2 cajeros, 1 en bodega…) solo con su nombre. A cada una
 * se le genera un PIN que se muestra una vez para entregárselo; entran tocando su nombre en un equipo del negocio.
 */
export function QuickTeamModal({
  roles,
  initialRoleId,
  onClose,
  onDone,
  onEnrolled,
}: {
  roles: RoleDto[]
  initialRoleId?: number
  onClose: () => void
  onDone: () => void
  onEnrolled?: () => void
}) {
  const usable = roles.filter((r) => r.systemCode !== 'DUENO')
  const [roleId, setRoleId] = useState<number | null>(usable.find((r) => r.id === initialRoleId)?.id ?? usable[0]?.id ?? null)
  const [names, setNames] = useState<string[]>(['', '', ''])
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)
  const [result, setResult] = useState<{ user: UserDto; pin: string }[] | null>(null)
  const filled = names.map((n) => n.trim()).filter(Boolean)
  const role = usable.find((r) => r.id === roleId)

  async function save() {
    if (!roleId) return setError('Elige el rol')
    if (!filled.length) return setError('Escribe al menos un nombre')
    setSaving(true)
    setError('')
    try {
      setResult(await api<{ user: UserDto; pin: string }[]>('/users/quick', { body: { roleIds: [roleId], names: filled } }))
    } catch (e) {
      setError(e instanceof ApiError ? (Object.values(e.fields)[0] ?? e.message) : 'No se pudieron crear')
    } finally {
      setSaving(false)
    }
  }

  if (result) {
    return (
      <Modal
        open
        title="Listo: entrégale a cada uno su PIN"
        onClose={onDone}
        footer={
          <>
            <Button variant="secondary" className="flex-1" icon="print" onClick={() => window.print()}>
              Imprimir
            </Button>
            <Button className="flex-1" onClick={onDone}>
              Ya los anoté
            </Button>
          </>
        }
      >
        <div className="space-y-3">
          <Banner tone="warning">Los PIN no se vuelven a mostrar. Si alguien lo olvida, le pones uno nuevo desde su tarjeta.</Banner>
          <ul className="divide-y divide-line-soft rounded-xl border border-line">
            {result.map((r) => (
              <li key={r.user.id} className="flex items-center justify-between px-3 py-2.5">
                <span className="font-semibold">{r.user.fullName}</span>
                <span className="num rounded-lg bg-navy px-3 py-1 text-lg font-extrabold tracking-[0.3em] text-white">{r.pin}</span>
              </li>
            ))}
          </ul>
          <p className="text-xs text-muted">Entran en un equipo autorizado del negocio: tocan su nombre y escriben su PIN. Cada uno ve solo lo suyo según su rol.</p>
          <DeviceCheck people={result.map((r) => ({ name: r.user.fullName, pin: r.pin, phone: r.user.phone }))} onEnrolled={onEnrolled} />
        </div>
      </Modal>
    )
  }

  return (
    <Modal
      open
      title="Agregar varias personas"
      onClose={onClose}
      footer={
        <>
          <Button variant="secondary" className="flex-1" onClick={onClose}>
            Cancelar
          </Button>
          <Button className="flex-1" icon="group_add" loading={saving} onClick={save}>
            Crear {filled.length || ''} {filled.length === 1 ? 'persona' : 'personas'}
          </Button>
        </>
      }
    >
      <div className="space-y-4">
        {error && <Banner>{error}</Banner>}
        <div>
          <div className="mb-1.5 text-xs font-semibold tracking-wide text-muted uppercase">¿Qué van a hacer?</div>
          <div className="flex flex-wrap gap-2">
            {usable.map((r) => (
              <button
                key={r.id}
                type="button"
                onClick={() => setRoleId(r.id)}
                aria-pressed={roleId === r.id}
                className={`h-10 rounded-xl border-2 px-3 text-sm font-semibold ${roleId === r.id ? 'border-primary bg-primary-tint text-primary-active' : 'border-line'}`}
              >
                {r.name}
              </button>
            ))}
          </div>
          {role?.description && <p className="mt-1.5 text-xs text-muted">{role.description}</p>}
        </div>
        <div className="space-y-2">
          <div className="text-xs font-semibold tracking-wide text-muted uppercase">Nombres</div>
          {names.map((n, i) => (
            <div key={i} className="flex gap-2">
              <input
                value={n}
                onChange={(e) => setNames((list) => list.map((x, j) => (j === i ? e.target.value : x)))}
                placeholder={`Persona ${i + 1}`}
                aria-label={`Nombre de la persona ${i + 1}`}
                className="h-12 flex-1 rounded-xl border border-line bg-card px-3 text-base outline-none focus:border-primary focus:ring-4 focus:ring-primary/15"
              />
              {names.length > 1 && (
                <button
                  type="button"
                  onClick={() => setNames((list) => list.filter((_, j) => j !== i))}
                  aria-label="Quitar"
                  className="flex h-12 w-12 items-center justify-center rounded-xl text-muted hover:bg-line-soft"
                >
                  <Icon name="close" />
                </button>
              )}
            </div>
          ))}
          {names.length < 30 && (
            <button type="button" onClick={() => setNames((l) => [...l, ''])} className="flex items-center gap-1 text-sm font-semibold text-primary">
              <Icon name="add" className="text-[18px]" /> Otra persona
            </button>
          )}
        </div>
        <p className="text-xs text-muted">No necesitan correo: a cada uno se le crea un PIN de 4 números. Si alguien también necesita entrar desde su casa, edítalo después y ponle correo y contraseña.</p>
      </div>
    </Modal>
  )
}

/** Poner o cambiar el PIN de un empleado. */
export function PinModal({ user, onClose, onSaved }: { user: UserDto; onClose: () => void; onSaved: (msg: string) => void }) {
  const [pin, setPin] = useState(randomPin)
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)
  async function save(value: string) {
    setSaving(true)
    setError('')
    try {
      await api(`/users/${user.id}/pin`, { body: { pin: value } })
      onSaved(value ? `PIN de ${user.fullName}: ${value}` : `${user.fullName} ya no tiene PIN`)
    } catch (e) {
      setError(e instanceof ApiError ? (e.fields.pin ? e.fields.pin.charAt(0).toUpperCase() + e.fields.pin.slice(1) : e.message) : 'No se pudo guardar')
    } finally {
      setSaving(false)
    }
  }
  return (
    <Modal
      open
      title={`PIN de ${user.fullName}`}
      onClose={onClose}
      footer={
        <>
          {user.hasPin && user.email && (
            <Button variant="ghost" onClick={() => save('')} disabled={saving}>
              Quitar PIN
            </Button>
          )}
          <Button className="flex-1" loading={saving} onClick={() => save(pin)}>
            Guardar PIN
          </Button>
        </>
      }
    >
      <div className="space-y-3">
        {error && <Banner>{error}</Banner>}
        <div className="flex items-end gap-2">
          <div className="flex-1">
            <Field label="PIN (4 a 6 números)" inputMode="numeric" value={pin} onChange={(e) => setPin(e.target.value.replace(/\D/g, '').slice(0, 6))} />
          </div>
          <Button variant="secondary" icon="casino" onClick={() => setPin(randomPin())}>
            Otro
          </Button>
        </div>
        <p className="text-xs text-muted">Es su PIN fijo: con él entra en cualquier equipo del negocio y, si su rol lo permite, autoriza operaciones. Cada persona tiene uno distinto. Al guardarlo se desbloquea si estaba bloqueado.</p>
      </div>
    </Modal>
  )
}

interface DeviceDto {
  id: number
  name: string
  createdBy: string | null
  createdAt: string
  lastUsedAt: string | null
  viaCode: boolean
  lastUserName: string | null
}

/** Ajustes del ingreso con PIN: código del negocio, modo estricto y minutos sin uso. */
export interface TeamAccess {
  code: string
  devicesOnly: boolean
  idleMinutes: number
  activeUsers: number
  maxUsers: number | null
}

export function useTeamAccess() {
  const [access, setAccess] = useState<TeamAccess | null>(null)
  const reload = useCallback(() => {
    api<TeamAccess>('/auth/team-access').then(setAccess).catch(() => setAccess(null))
  }, [])
  useEffect(reload, [reload])
  return { access, setAccess, reload }
}

/** Enlace de ingreso: abre el POS con el código ya escrito (el equipo queda recordado). */
export function joinLink(code: string) {
  return `${window.location.origin}/login?codigo=${encodeURIComponent(code)}`
}

/** WhatsApp con todo lo que necesita para entrar. Si tiene celular colombiano de 10 dígitos, va directo a su chat. */
export function whatsappLink(p: { name: string; pin?: string; phone?: string | null }, storeName: string, code: string) {
  const first = p.name.trim().split(/\s+/)[0]
  const lines = [
    `Hola ${first}, ya tienes acceso al punto de venta de ${storeName}.`,
    '',
    `1. Abre este enlace en tu celular o en la tablet del negocio: ${joinLink(code)}`,
    `2. Toca tu nombre: ${p.name.trim()}`,
    p.pin ? `3. Escribe tu PIN: ${p.pin}` : '3. Escribe tu PIN',
    '',
    `Si te pide el código del negocio: ${code}`,
    'Tu PIN es solo tuyo: no se lo compartas a nadie.',
  ]
  const digits = (p.phone ?? '').replace(/\D/g, '')
  const to = digits.length === 10 && digits.startsWith('3') ? '57' + digits : digits.length >= 11 ? digits : ''
  return `https://wa.me/${to}?text=${encodeURIComponent(lines.join('\n'))}`
}

/**
 * Después de crear a alguien con PIN: cómo entra (código del negocio + su nombre + su PIN) con botón para mandárselo
 * por WhatsApp. Si el negocio está en "Solo en equipos autorizados", dice en qué equipos puede entrar o deja autorizar
 * este ahí mismo.
 */
export function DeviceCheck({ people = [], onEnrolled }: { people?: { name: string; pin?: string; phone?: string | null }[]; onEnrolled?: () => void }) {
  const toast = useToast()
  const { me } = useAuth()
  const { access } = useTeamAccess()
  const [devices, setDevices] = useState<DeviceDto[] | null>(null)
  const [name, setName] = useState('Tablet de meseros')
  const [busy, setBusy] = useState(false)

  const load = useCallback(() => {
    api<DeviceDto[]>('/auth/devices').then(setDevices).catch(() => setDevices(null))
  }, [])
  useEffect(load, [load])

  async function enroll() {
    setBusy(true)
    try {
      const d = await api<{ id: number; name: string; token: string }>('/auth/devices', { body: { name } })
      setPinDevice({ id: d.id, token: d.token, name: d.name, storeName: me?.tenant.name ?? '' })
      toast(`"${d.name}" quedó autorizado`)
      load()
      onEnrolled?.()
    } catch (e) {
      toast(e instanceof ApiError ? e.message : 'No se pudo autorizar', 'danger')
    } finally {
      setBusy(false)
    }
  }

  if (!access) return null
  const store = me?.tenant.name ?? 'el negocio'

  if (!access.devicesOnly) {
    return (
      <div className="space-y-2 rounded-xl border border-line bg-canvas p-3 text-sm">
        <div className="font-semibold">Así entra, en cualquier celular o tablet:</div>
        <ol className="list-decimal space-y-0.5 pl-5 text-muted">
          <li>
            Abre el POS y escribe el código del negocio <b className="num text-ink tracking-wider">{access.code}</b> (solo la primera vez en ese equipo).
          </li>
          <li>Toca su nombre.</li>
          <li>Escribe su PIN. Siempre el mismo.</li>
        </ol>
        <div className="flex flex-wrap gap-2 pt-1">
          {people.map((p) => (
            <a
              key={p.name}
              href={whatsappLink(p, store, access.code)}
              target="_blank"
              rel="noreferrer"
              className="inline-flex h-10 items-center gap-1.5 rounded-xl bg-[#25D366] px-3 text-sm font-bold text-white hover:brightness-95"
            >
              <Icon name="chat" className="text-[18px]" /> {people.length > 1 ? p.name.split(' ')[0] : 'Enviar por WhatsApp'}
            </a>
          ))}
        </div>
      </div>
    )
  }

  if (!devices) return null
  if (devices.length > 0) {
    return (
      <div className="flex items-start gap-2 rounded-xl bg-success-soft px-3 py-2.5 text-sm text-success-ink">
        <Icon name="check_circle" className="mt-0.5 text-[18px]" />
        <span>
          Ya puede entrar con su PIN en: <b>{devices.map((d) => d.name).join(', ')}</b>.
        </span>
      </div>
    )
  }
  return (
    <div className="space-y-2 rounded-xl border border-amber-200 bg-warning-soft p-3 text-sm">
      <div className="flex items-start gap-2 font-semibold text-warning-ink">
        <Icon name="warning" className="mt-0.5 text-[18px]" />
        <span>Su PIN todavía no funciona: el negocio está en "Solo en equipos autorizados" y no hay ninguno.</span>
      </div>
      <p className="text-xs text-muted">Si este es el equipo donde va a trabajar, autorízalo ahora. Si es otro, abre el POS en ese equipo y autorízalo desde Empleados.</p>
      <div className="flex flex-wrap items-end gap-2">
        <div className="min-w-40 flex-1">
          <Field label="Nombre de este equipo" value={name} onChange={(e) => setName(e.target.value)} placeholder="Caja principal, Tablet terraza…" />
        </div>
        <Button icon="add_to_home_screen" loading={busy} onClick={enroll}>
          Autorizar este equipo
        </Button>
      </div>
    </div>
  )
}

const IDLE_OPTIONS = [
  [0, 'Nunca'],
  [1, '1 minuto'],
  [2, '2 minutos'],
  [5, '5 minutos'],
  [10, '10 minutos'],
  [15, '15 minutos'],
  [30, '30 minutos'],
] as const

/**
 * Cómo entran los empleados con PIN: el código del negocio (se escribe una vez por equipo), cambiarlo si se filtró,
 * el modo estricto "Solo en equipos autorizados", tras cuánto tiempo quieto vuelve a "¿Quién eres?" y los equipos
 * desde los que se ha entrado (con quién lo usó por última vez), para sacar los que ya no se usan.
 */
export function TeamAccessCard() {
  const toast = useToast()
  const { me } = useAuth()
  const { access, setAccess } = useTeamAccess()
  const [devices, setDevices] = useState<DeviceDto[] | null>(null)
  const [here, setHere] = useState(getPinDevice)
  const [naming, setNaming] = useState(false)
  const [name, setName] = useState('Tablet de meseros')
  const [busy, setBusy] = useState(false)
  const [confirmRotate, setConfirmRotate] = useState(false)

  const load = useCallback(() => {
    api<DeviceDto[]>('/auth/devices').then(setDevices).catch(() => setDevices([]))
  }, [])
  useEffect(load, [load])
  const hereActive = here && devices?.some((d) => d.id === here.id)

  async function update(body: Partial<Pick<TeamAccess, 'devicesOnly' | 'idleMinutes'>>, msg: string) {
    try {
      setAccess(await api<TeamAccess>('/auth/team-access', { method: 'PUT', body }))
      toast(msg)
      load()
    } catch (e) {
      toast(e instanceof ApiError ? e.message : 'No se pudo guardar', 'danger')
    }
  }

  async function rotate() {
    try {
      setAccess(await api<TeamAccess>('/auth/team-access/code', { method: 'POST' }))
      setConfirmRotate(false)
      toast('Código nuevo listo. Los equipos que ya entraron siguen funcionando.')
    } catch (e) {
      toast(e instanceof ApiError ? e.message : 'No se pudo cambiar', 'danger')
    }
  }

  async function enroll() {
    setBusy(true)
    try {
      const d = await api<{ id: number; name: string; token: string }>('/auth/devices', { body: { name } })
      setPinDevice({ id: d.id, token: d.token, name: d.name, storeName: me?.tenant.name ?? '' })
      setHere(getPinDevice())
      setNaming(false)
      toast(`"${d.name}" quedó autorizado: al cerrar sesión aquí, el equipo pedirá nombre y PIN`)
      load()
    } catch (e) {
      toast(e instanceof ApiError ? e.message : 'No se pudo autorizar', 'danger')
    } finally {
      setBusy(false)
    }
  }

  async function revoke(d: DeviceDto) {
    try {
      await api(`/auth/devices/${d.id}`, { method: 'DELETE' })
      if (here?.id === d.id) {
        clearPinDevice()
        setHere(null)
      }
      toast(`"${d.name}" ya no entra con PIN`)
      load()
    } catch (e) {
      toast(e instanceof ApiError ? e.message : 'No se pudo quitar', 'danger')
    }
  }

  async function copy(text: string, msg: string) {
    try {
      await navigator.clipboard.writeText(text)
      toast(msg)
    } catch {
      toast('No se pudo copiar', 'danger')
    }
  }

  return (
    <Card className="space-y-4 p-4">
      <div>
        <h3 className="flex items-center gap-2 font-semibold">
          <Icon name="dialpad" className="text-[20px] text-primary" /> Cómo entran los empleados con PIN
        </h3>
        <p className="text-sm text-muted">Cada empleado tiene un PIN fijo. La primera vez en un celular o tablet escribe el código del negocio; después solo toca su nombre y escribe su PIN.</p>
      </div>

      {access && !access.devicesOnly && (
        <div className="flex flex-wrap items-center gap-3 rounded-xl bg-canvas p-3">
          <div className="min-w-0 flex-1">
            <div className="text-xs font-semibold tracking-wide text-muted uppercase">Código del negocio</div>
            <div className="num text-2xl font-extrabold tracking-[0.15em]">{access.code}</div>
          </div>
          <Button size="sm" variant="secondary" icon="content_copy" onClick={() => copy(access.code, 'Código copiado')}>
            Copiar
          </Button>
          <Button size="sm" variant="secondary" icon="link" onClick={() => copy(joinLink(access.code), 'Enlace de ingreso copiado')}>
            Copiar enlace
          </Button>
          <Button size="sm" variant="ghost" icon="autorenew" onClick={() => setConfirmRotate(true)}>
            Cambiar código
          </Button>
        </div>
      )}
      {confirmRotate && (
        <Banner tone="warning">
          <div className="space-y-2">
            <div>Si el código se filtró, cámbialo: el viejo deja de servir para equipos nuevos. Los equipos que ya entraron siguen funcionando.</div>
            <div className="flex gap-2">
              <Button size="sm" variant="secondary" onClick={() => setConfirmRotate(false)}>
                Cancelar
              </Button>
              <Button size="sm" onClick={rotate}>
                Sí, cambiarlo
              </Button>
            </div>
          </div>
        </Banner>
      )}

      {access && (
        <div className="grid gap-3 sm:grid-cols-2">
          <label className="flex cursor-pointer items-start gap-3 rounded-xl border border-line p-3">
            <input
              type="checkbox"
              checked={access.devicesOnly}
              onChange={(e) =>
                update(
                  { devicesOnly: e.target.checked },
                  e.target.checked ? 'Listo: solo entran los equipos que autorices' : 'Listo: el código del negocio vuelve a servir',
                )
              }
              className="mt-0.5 h-4 w-4 accent-primary"
            />
            <span>
              <span className="block text-sm font-semibold">Solo en equipos autorizados</span>
              <span className="block text-xs text-muted">
                Control estricto: el código no sirve y tú autorizas cada equipo. Al activarlo, los que entraron con el código quedan por fuera.
              </span>
            </span>
          </label>
          <div className="rounded-xl border border-line p-3">
            <SelectField
              label="Volver a ¿Quién eres? si queda quieto"
              value={String(access.idleMinutes)}
              onChange={(e) => update({ idleMinutes: Number(e.target.value) }, 'Guardado')}
            >
              {IDLE_OPTIONS.map(([v, l]) => (
                <option key={v} value={v}>
                  {l}
                </option>
              ))}
            </SelectField>
            <p className="mt-1 text-xs text-muted">Para que nadie pida a nombre de otro en la tablet compartida. No aplica a la pantalla de cocina.</p>
          </div>
        </div>
      )}

      <div className="space-y-2">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="text-xs font-semibold tracking-wide text-muted uppercase">Equipos desde los que se ha entrado</div>
          {access?.devicesOnly && !hereActive && !naming && (
            <Button size="sm" icon="add_to_home_screen" onClick={() => setNaming(true)}>
              Autorizar este equipo
            </Button>
          )}
        </div>
        {naming && (
          <div className="flex flex-wrap items-end gap-2 rounded-xl bg-canvas p-3">
            <div className="min-w-48 flex-1">
              <Field label="¿Cómo se llama este equipo?" value={name} onChange={(e) => setName(e.target.value)} placeholder="Caja principal, Tablet terraza…" />
            </div>
            <Button variant="secondary" onClick={() => setNaming(false)}>
              Cancelar
            </Button>
            <Button loading={busy} onClick={enroll}>
              Autorizar
            </Button>
          </div>
        )}
        {devices && devices.length === 0 && <p className="text-sm text-muted">Todavía ninguno. Aparecen aquí cuando alguien entra con el código del negocio.</p>}
        {devices && devices.length > 0 && (
          <ul className="divide-y divide-line-soft rounded-xl border border-line">
            {devices.map((d) => (
              <li key={d.id} className="flex items-center gap-3 px-3 py-2.5 text-sm">
                <Icon name="devices" className="text-[20px] text-muted" />
                <div className="min-w-0 flex-1">
                  <div className="truncate font-semibold">
                    {d.name}
                    {here?.id === d.id && <span className="ml-2 rounded-md bg-primary-tint px-1.5 py-0.5 text-[11px] font-bold text-primary-active">Este equipo</span>}
                  </div>
                  <div className="text-xs text-muted">
                    {d.lastUsedAt ? `Último ingreso ${relative(d.lastUsedAt)}${d.lastUserName ? ` · ${d.lastUserName}` : ''}` : 'Sin ingresos todavía'}
                    {' · '}
                    {d.viaCode ? 'entró con el código' : `autorizado${d.createdBy ? ` por ${d.createdBy}` : ''}`}
                  </div>
                </div>
                <Button size="sm" variant="ghost" icon="block" onClick={() => revoke(d)}>
                  Quitar
                </Button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </Card>
  )
}
