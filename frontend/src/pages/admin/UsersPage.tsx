import { useCallback, useEffect, useMemo, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { Banner, Button, Card, Chip, EmptyState, Field, Icon, Modal, PasswordField, Spinner, useToast } from '../../components/ui'
import { api, ApiError } from '../../lib/api'
import { useAuth } from '../../lib/auth'
import { initials, relative } from '../../lib/format'
import type { RoleDto, UserDto } from '../../lib/types'
import { DeviceCheck, PinModal, QuickTeamModal, randomPin, TeamAccessCard, useTeamAccess } from './TeamAccessParts'

type Editing = { mode: 'new'; roleId?: number } | { mode: 'edit'; user: UserDto }

/** Cargos que trabajan en los equipos del negocio: entran con PIN. Los de oficina entran con correo desde cualquier lugar. */
const PIN_ROLES = new Set(['CAJERO', 'MESERO', 'COCINA', 'INVENTARIO', 'COMPRAS', 'SUPERVISOR'])
const EMAIL_ROLES = new Set(['ADMINISTRADOR', 'CONTADOR', 'AUDITOR'])
/** Trabajan en el local (PIN) pero a veces revisan desde afuera: el correo se les sugiere como opción. */
const EMAIL_OPTIONAL = new Set(['SUPERVISOR', 'COMPRAS'])

/** "Entró hoy 10:32 · Tablet de meseros" si entró hoy. */
function todayLogin(u: UserDto): string | null {
  if (!u.lastLoginAt) return null
  const d = new Date(u.lastLoginAt)
  if (d.toDateString() !== new Date().toDateString()) return null
  const time = d.toLocaleTimeString('es-CO', { hour: 'numeric', minute: '2-digit' })
  return `Entró hoy ${time}${u.lastLoginDevice ? ` · ${u.lastLoginDevice}` : ''}`
}

export default function UsersPage() {
  const { me, can } = useAuth()
  const toast = useToast()
  const [params, setParams] = useSearchParams()
  const roleFilter = Number(params.get('rol')) || null
  const [created, setCreated] = useState<{ name: string; pin?: string; phone?: string } | null>(null)
  const { access } = useTeamAccess()
  const [devicesKey, setDevicesKey] = useState(0)
  const [users, setUsers] = useState<UserDto[] | null>(null)
  const [roles, setRoles] = useState<RoleDto[]>([])
  const [error, setError] = useState('')
  const [query, setQuery] = useState('')
  const [showInactive, setShowInactive] = useState(false)
  const [editing, setEditing] = useState<Editing | null>(null)
  const [pwdUser, setPwdUser] = useState<UserDto | null>(null)
  const [pinUser, setPinUser] = useState<UserDto | null>(null)
  const [quick, setQuick] = useState(false)
  const manage = can('USUARIOS_GESTIONAR')

  const load = useCallback(async () => {
    try {
      const [u, r] = await Promise.all([api<UserDto[]>('/users'), api<RoleDto[]>('/roles').catch(() => [])])
      setUsers(u)
      setRoles(r)
    } catch (e) {
      setError(e instanceof ApiError ? e.message : 'No se pudo cargar')
    }
  }, [])

  useEffect(() => {
    load()
  }, [load])

  // Viene de "Agregar persona" en Roles y permisos: abre el formulario con ese cargo ya elegido.
  useEffect(() => {
    const nuevo = Number(params.get('nuevo'))
    if (!nuevo || !manage) return
    setEditing({ mode: 'new', roleId: nuevo })
    setParams(
      (p) => {
        p.delete('nuevo')
        return p
      },
      { replace: true },
    )
  }, [params, setParams, manage])

  const visible = useMemo(() => {
    const q = query.trim().toLowerCase()
    return (users ?? []).filter(
      (u) =>
        (showInactive || u.active) &&
        (!roleFilter || u.roles.some((r) => r.id === roleFilter)) &&
        (!q || u.fullName.toLowerCase().includes(q) || (u.email ?? '').toLowerCase().includes(q)),
    )
  }, [users, query, showInactive, roleFilter])
  const filterRole = roles.find((r) => r.id === roleFilter)

  async function toggleActive(u: UserDto) {
    try {
      await api(`/users/${u.id}/${u.active ? 'deactivate' : 'activate'}`, { method: 'POST' })
      toast(u.active ? `${u.fullName} quedó desactivado` : `${u.fullName} está activo otra vez`)
      load()
    } catch (e) {
      toast(e instanceof ApiError ? e.message : 'No se pudo cambiar', 'danger')
    }
  }

  async function unlock(u: UserDto) {
    await api(`/users/${u.id}/unlock`, { method: 'POST' })
    toast(`${u.fullName} desbloqueado`)
    load()
  }

  if (error) return <Banner>{error}</Banner>
  if (!users) return <Spinner />

  const activeCount = users.filter((u) => u.active).length
  const max = access?.maxUsers ?? null
  const left = max == null ? null : Math.max(0, max - activeCount)
  const full = left === 0

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h2 className="text-[22px] font-semibold tracking-tight">Empleados</h2>
          <p className="text-sm text-muted">
            {max != null ? `${activeCount} de ${max} empleados activos` : `${activeCount} ${activeCount === 1 ? 'persona activa' : 'personas activas'}`} · los desactivados
            conservan todo su historial
          </p>
        </div>
        {manage && (
          <div className="flex flex-wrap gap-2">
            <Button variant="secondary" icon="group_add" disabled={full} onClick={() => setQuick(true)}>
              Agregar varios
            </Button>
            <Button icon="person_add" disabled={full} onClick={() => setEditing({ mode: 'new', roleId: roleFilter ?? undefined })}>
              Nuevo empleado
            </Button>
          </div>
        )}
      </div>

      {manage && full && (
        <Banner tone="warning">
          Llegaste al tope de {max} empleados activos (contándote a ti). Desactiva a quien ya no trabaje contigo para agregar a alguien nuevo: conserva todo su
          historial.
        </Banner>
      )}

      <div className="flex flex-wrap items-center gap-2">
        <div className="relative min-w-56 flex-1">
          <Icon name="search" className="pointer-events-none absolute top-1/2 left-3 -translate-y-1/2 text-[20px] text-muted" />
          <input
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Buscar por nombre o correo"
            className="h-12 w-full rounded-xl border border-line bg-card pr-3 pl-10 text-base outline-none focus:border-primary focus:ring-4 focus:ring-primary/15"
          />
        </div>
        <label className="flex h-12 items-center gap-2 rounded-xl border border-line bg-card px-3 text-sm font-medium">
          <input type="checkbox" checked={showInactive} onChange={(e) => setShowInactive(e.target.checked)} className="h-4 w-4 accent-primary" />
          Ver desactivados
        </label>
        {filterRole && (
          <button
            type="button"
            onClick={() => setParams({}, { replace: true })}
            className="flex h-12 items-center gap-1.5 rounded-xl border border-primary bg-primary-tint px-3 text-sm font-semibold text-primary-active"
          >
            Solo {filterRole.name}
            <Icon name="close" className="text-[18px]" aria-label="Quitar filtro" />
          </button>
        )}
      </div>

      {visible.length === 0 ? (
        <Card>
          <EmptyState icon="group" title="No hay empleados con ese filtro" />
        </Card>
      ) : (
        <div className="grid gap-3 md:grid-cols-2">
          {visible.map((u) => (
            <Card key={u.id} className={`p-4 ${u.active ? '' : 'opacity-60'}`}>
              <div className="flex items-start gap-3">
                <div className={`flex h-11 w-11 shrink-0 items-center justify-center rounded-full text-sm font-bold text-white ${u.owner ? 'bg-primary' : 'bg-navy'}`}>
                  {initials(u.fullName)}
                </div>
                <div className="min-w-0 flex-1">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <span className="truncate font-semibold">{u.fullName}</span>
                    {u.id === me?.id && <Chip tone="primary">Tú</Chip>}
                    {!u.active && <Chip tone="neutral">Desactivado</Chip>}
                    {u.locked && (
                      <Chip tone="danger" icon="lock">
                        Bloqueado
                      </Chip>
                    )}
                  </div>
                  <div className="flex items-center gap-1.5 truncate text-sm text-muted">
                    {u.email ?? 'Sin correo'}
                    {u.hasPin && (
                      <span className="flex shrink-0 items-center gap-0.5 rounded-md bg-primary-tint px-1.5 text-[11px] font-bold text-primary-active">
                        <Icon name="dialpad" className="text-[13px]" /> PIN
                      </span>
                    )}
                  </div>
                  <div className="mt-2 flex flex-wrap gap-1">
                    {u.roles.map((r) => (
                      <Chip key={r.id} tone={r.systemCode === 'DUENO' ? 'primary' : 'neutral'}>
                        {r.name}
                      </Chip>
                    ))}
                  </div>
                  {todayLogin(u) ? (
                    <div className="mt-2 flex items-center gap-1 text-xs font-semibold text-success-ink">
                      <span className="h-2 w-2 rounded-full bg-success" /> {todayLogin(u)}
                    </div>
                  ) : (
                    <div className="mt-2 text-xs text-muted">Último ingreso: {relative(u.lastLoginAt)}</div>
                  )}
                </div>
              </div>
              {manage && (
                <div className="mt-3 flex flex-wrap gap-1.5 border-t border-line-soft pt-3">
                  <Button size="sm" variant="soft" icon="edit" onClick={() => setEditing({ mode: 'edit', user: u })}>
                    Editar
                  </Button>
                  {!u.owner && (
                    <Button size="sm" variant="ghost" icon="dialpad" onClick={() => setPinUser(u)}>
                      {u.hasPin ? 'Cambiar PIN' : 'Poner PIN'}
                    </Button>
                  )}
                  {u.email && (
                    <Button size="sm" variant="ghost" icon="key" onClick={() => setPwdUser(u)}>
                      Contraseña
                    </Button>
                  )}
                  {u.locked && (
                    <Button size="sm" variant="ghost" icon="lock_open" onClick={() => unlock(u)}>
                      Desbloquear
                    </Button>
                  )}
                  {u.id !== me?.id && (
                    <Button size="sm" variant="ghost" icon={u.active ? 'person_off' : 'person_check'} onClick={() => toggleActive(u)}>
                      {u.active ? 'Desactivar' : 'Activar'}
                    </Button>
                  )}
                </div>
              )}
            </Card>
          ))}
        </div>
      )}

      {manage && <TeamAccessCard key={devicesKey} />}

      {quick && (
        <QuickTeamModal
          roles={roles}
          initialRoleId={roleFilter ?? undefined}
          onEnrolled={() => setDevicesKey((k) => k + 1)}
          onClose={() => setQuick(false)}
          onDone={() => {
            setQuick(false)
            load()
          }}
        />
      )}
      {created && (
        <Modal
          open
          title={`${created.name} ya está creado`}
          onClose={() => setCreated(null)}
          footer={
            <Button className="flex-1" onClick={() => setCreated(null)}>
              Listo
            </Button>
          }
        >
          <div className="space-y-3">
            {created.pin ? (
              <>
                <div className="flex items-center justify-between rounded-xl border border-line px-3 py-2.5">
                  <span className="text-sm text-muted">Su PIN</span>
                  <span className="num rounded-lg bg-navy px-3 py-1 text-lg font-extrabold tracking-[0.3em] text-white">{created.pin}</span>
                </div>
                <p className="text-xs text-muted">Anótalo y entrégaselo: no se vuelve a mostrar. Si lo olvida, le pones uno nuevo desde su tarjeta.</p>
                <DeviceCheck people={[{ name: created.name, pin: created.pin, phone: created.phone }]} onEnrolled={() => setDevicesKey((k) => k + 1)} />
              </>
            ) : (
              <p className="text-sm">Ya puede entrar con su correo y la contraseña que le pusiste, desde cualquier computador o celular.</p>
            )}
          </div>
        </Modal>
      )}
      {pinUser && (
        <PinModal
          user={pinUser}
          onClose={() => setPinUser(null)}
          onSaved={(msg) => {
            setPinUser(null)
            toast(msg)
            load()
          }}
        />
      )}
      {editing && (
        <UserForm
          editing={editing}
          roles={roles}
          left={left}
          onClose={() => setEditing(null)}
          onCreated={(c) => {
            setEditing(null)
            setCreated(c)
            load()
          }}
          onSaved={(msg) => {
            setEditing(null)
            toast(msg)
            load()
          }}
        />
      )}
      {pwdUser && (
        <PasswordForm
          user={pwdUser}
          onClose={() => setPwdUser(null)}
          onSaved={() => {
            setPwdUser(null)
            toast('Contraseña asignada. Sus sesiones abiertas se cerraron.')
          }}
        />
      )}
    </div>
  )
}

function UserForm({
  editing,
  roles,
  left,
  onClose,
  onSaved,
  onCreated,
}: {
  editing: Editing
  roles: RoleDto[]
  /** Cupos libres (null = sin tope). */
  left: number | null
  onClose: () => void
  onSaved: (msg: string) => void
  onCreated: (c: { name: string; pin?: string; phone?: string }) => void
}) {
  const initial = editing.mode === 'edit' ? editing.user : null
  const isNew = editing.mode === 'new'
  const presetRole = editing.mode === 'new' ? roles.find((r) => r.id === editing.roleId) : undefined
  const [fullName, setFullName] = useState(initial?.fullName ?? '')
  const [email, setEmail] = useState(initial?.email ?? '')
  const [phone, setPhone] = useState(initial?.phone ?? '')
  const [password, setPassword] = useState('')
  // Nuevo: cómo entra. PIN (en los equipos del negocio) y/o correo y contraseña (desde cualquier lugar).
  // Se propone según el cargo elegido, hasta que el dueño lo cambie a mano.
  const [withPin, setWithPin] = useState(!EMAIL_ROLES.has(presetRole?.systemCode ?? ''))
  const [withEmail, setWithEmail] = useState(EMAIL_ROLES.has(presetRole?.systemCode ?? ''))
  const [loginTouched, setLoginTouched] = useState(false)
  const [pin, setPin] = useState(randomPin)
  const [roleIds, setRoleIds] = useState<Set<number>>(new Set(initial?.roles.map((r) => r.id) ?? (presetRole ? [presetRole.id] : [])))
  const [fields, setFields] = useState<Record<string, string>>({})
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)
  // Casi siempre una persona tiene un solo cargo: se elige uno. "Tiene otro cargo también" deja marcar varios.
  const [several, setSeveral] = useState((initial?.roles.length ?? 0) > 1)
  // El dueño no se asigna desde aquí a una persona nueva.
  const choosable = roles.filter((r) => r.systemCode !== 'DUENO' || initial?.roles.some((x) => x.id === r.id))

  function suggestLogin(ids: Set<number>) {
    if (!isNew || loginTouched) return
    const codes = roles.filter((r) => ids.has(r.id)).map((r) => r.systemCode ?? '')
    const office = codes.some((c) => EMAIL_ROLES.has(c))
    const floor = codes.some((c) => PIN_ROLES.has(c)) || codes.length === 0 || codes.some((c) => !c)
    setWithPin(floor || !office)
    setWithEmail(office)
  }

  function toggle(id: number) {
    const n = several ? new Set(roleIds) : new Set<number>()
    if (several && n.has(id)) n.delete(id)
    else n.add(id)
    setRoleIds(n)
    suggestLogin(n)
  }
  const pickedCodes = roles.filter((r) => roleIds.has(r.id)).map((r) => r.systemCode ?? '')
  const emailOptional = pickedCodes.some((c) => EMAIL_OPTIONAL.has(c)) && !withEmail

  async function save() {
    setFields({})
    setError('')
    if (roleIds.size === 0) return setError('Elige qué cargo tiene.')
    if (isNew && !withPin && !withEmail) return setError('Elige cómo va a entrar: con PIN, con correo y contraseña, o las dos.')
    setSaving(true)
    try {
      const body = {
        fullName,
        email: !isNew || withEmail ? email.trim() || null : null,
        phone,
        roleIds: [...roleIds],
        ...(isNew ? { password: withEmail ? password : undefined, pin: withPin ? pin : undefined } : {}),
      }
      if (editing.mode === 'new') {
        await api('/users', { body })
        onCreated({ name: fullName.trim(), pin: withPin ? pin : undefined, phone: phone.trim() || undefined })
      } else {
        await api(`/users/${editing.user.id}`, { method: 'PUT', body })
        onSaved('Cambios guardados')
      }
    } catch (e) {
      if (e instanceof ApiError) {
        setFields(e.fields)
        if (!Object.keys(e.fields).length) setError(e.message)
      }
    } finally {
      setSaving(false)
    }
  }

  const loginOption = (on: boolean, set: (v: boolean) => void, label: string) => (
    <input
      type="checkbox"
      checked={on}
      onChange={(e) => {
        setLoginTouched(true)
        set(e.target.checked)
      }}
      aria-label={label}
      className="mt-0.5 h-4 w-4 accent-primary"
    />
  )

  return (
    <Modal
      open
      onClose={onClose}
      title={isNew ? (presetRole ? `Nuevo ${presetRole.name.toLowerCase()}` : 'Nuevo empleado') : `Editar a ${initial?.fullName}`}
      footer={
        <>
          <Button variant="secondary" className="flex-1" onClick={onClose}>
            Cancelar
          </Button>
          <Button className="flex-1" onClick={save} loading={saving}>
            {isNew ? 'Crear' : 'Guardar'}
          </Button>
        </>
      }
    >
      <div className="space-y-4">
        {error && <Banner>{error}</Banner>}
        {isNew && left != null && left <= 3 && (
          <Banner tone="warning">{left === 1 ? 'Te queda 1 cupo de empleado.' : `Te quedan ${left} cupos de empleados.`}</Banner>
        )}
        <div>
          <div className="mb-1.5 text-xs font-semibold tracking-wide text-muted uppercase">{isNew ? '1. ¿Qué cargo tiene?' : 'Cargo'}</div>
          {fields.roleIds && <p className="mb-2 text-xs font-medium text-danger-ink">{fields.roleIds}</p>}
          <div className="grid gap-2 sm:grid-cols-2">
            {choosable.map((r) => (
              <label
                key={r.id}
                className={`flex cursor-pointer items-start gap-3 rounded-xl border p-3 transition ${roleIds.has(r.id) ? 'border-primary bg-primary-tint' : 'border-line hover:bg-canvas'}`}
              >
                <input
                  type={several ? 'checkbox' : 'radio'}
                  name="cargo"
                  checked={roleIds.has(r.id)}
                  onChange={() => toggle(r.id)}
                  className="mt-0.5 h-4 w-4 accent-primary"
                />
                <div className="min-w-0">
                  <div className="text-sm font-semibold">{r.name}</div>
                  {r.description && <div className="line-clamp-2 text-xs text-muted">{r.description}</div>}
                </div>
              </label>
            ))}
          </div>
          {several ? (
            <p className="mt-1.5 text-xs text-muted">Marca todos los que tenga: recibe la suma de los permisos.</p>
          ) : (
            <button type="button" onClick={() => setSeveral(true)} className="mt-1.5 flex items-center gap-1 text-xs font-semibold text-primary hover:underline">
              <Icon name="add" className="text-[16px]" /> Tiene otro cargo también
            </button>
          )}
        </div>
        {isNew && <div className="text-xs font-semibold tracking-wide text-muted uppercase">2. ¿Quién es?</div>}
        <Field label="Nombre completo" value={fullName} onChange={(e) => setFullName(e.target.value)} error={fields.fullName} />
        <Field label="Celular (opcional)" type="tel" value={phone} onChange={(e) => setPhone(e.target.value)} error={fields.phone} />
        {isNew ? (
          <div className="space-y-2">
            <div className="text-xs font-semibold tracking-wide text-muted uppercase">3. ¿Cómo va a entrar?</div>
            <div className={`flex items-start gap-3 rounded-xl border p-3 ${withPin ? 'border-primary bg-primary-tint' : 'border-line'}`}>
              {loginOption(withPin, setWithPin, 'Con PIN')}
              <div className="flex-1">
                <div className="text-sm font-semibold">Con PIN en los equipos del negocio</div>
                <div className="text-xs text-muted">Sin correo. Un PIN fijo que le sirve en cualquier celular o tablet del negocio. Ideal para meseros, cajeros, bodega y cocina.</div>
                {withPin && (
                  <div className="mt-2 flex items-end gap-2">
                    <div className="w-32">
                      <Field label="PIN" inputMode="numeric" value={pin} onChange={(e) => setPin(e.target.value.replace(/[^0-9]/g, '').slice(0, 6))} error={fields.pin} />
                    </div>
                    <Button size="sm" variant="secondary" icon="casino" onClick={() => setPin(randomPin())}>
                      Otro
                    </Button>
                  </div>
                )}
              </div>
            </div>
            <div className={`flex items-start gap-3 rounded-xl border p-3 ${withEmail ? 'border-primary bg-primary-tint' : 'border-line'}`}>
              {loginOption(withEmail, setWithEmail, 'Con correo y contraseña')}
              <div className="flex-1">
                <div className="flex flex-wrap items-center gap-1.5 text-sm font-semibold">
                  Con correo y contraseña
                  {emailOptional && <span className="rounded-md bg-primary-tint px-1.5 py-0.5 text-[11px] font-bold text-primary-active">Opcional para este cargo</span>}
                </div>
                <div className="text-xs text-muted">
                  {emailOptional
                    ? 'Márcalo si también revisa ventas o pedidos desde fuera del local.'
                    : 'Para entrar desde cualquier lugar (administradores, contador, supervisores).'}
                </div>
                {withEmail && (
                  <div className="mt-2 space-y-3">
                    <Field label="Correo" type="email" value={email} onChange={(e) => setEmail(e.target.value)} error={fields.email} />
                    <PasswordField
                      label="Contraseña inicial"
                      value={password}
                      onChange={(e) => setPassword(e.target.value)}
                      error={fields.password}
                      hint="Entrégasela al empleado; puede cambiarla en Mi cuenta."
                    />
                  </div>
                )}
              </div>
            </div>
          </div>
        ) : (
          <Field
            label="Correo (opcional si entra con PIN)"
            type="email"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            error={fields.email}
            hint={initial?.email ? undefined : 'Si le pones correo, después asígnale una contraseña con el botón Contraseña.'}
          />
        )}
      </div>
    </Modal>
  )
}

function PasswordForm({ user, onClose, onSaved }: { user: UserDto; onClose: () => void; onSaved: () => void }) {
  const [password, setPassword] = useState('')
  const [fields, setFields] = useState<Record<string, string>>({})
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)

  async function save() {
    setSaving(true)
    setFields({})
    setError('')
    try {
      await api(`/users/${user.id}/password`, { body: { password } })
      onSaved()
    } catch (e) {
      if (e instanceof ApiError) {
        setFields(e.fields)
        if (!Object.keys(e.fields).length) setError(e.message)
      }
    } finally {
      setSaving(false)
    }
  }

  return (
    <Modal
      open
      onClose={onClose}
      title={`Contraseña de ${user.fullName}`}
      footer={
        <>
          <Button variant="secondary" className="flex-1" onClick={onClose}>
            Cancelar
          </Button>
          <Button className="flex-1" onClick={save} loading={saving}>
            Asignar
          </Button>
        </>
      }
    >
      <div className="space-y-4">
        {error && <Banner>{error}</Banner>}
        <PasswordField
          label="Contraseña nueva"
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          error={fields.password}
          hint="Al guardarla se cierran las sesiones abiertas de este usuario."
        />
      </div>
    </Modal>
  )
}
