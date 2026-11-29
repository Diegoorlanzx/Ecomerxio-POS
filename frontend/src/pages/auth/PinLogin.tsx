import { useEffect, useRef, useState, type FormEvent } from 'react'
import { Banner, Button, Field, Icon, Spinner } from '../../components/ui'
import { api, ApiError } from '../../lib/api'
import { initials } from '../../lib/format'
import { clearPinDevice, guessDeviceName, setPinDevice, setPinSession, type PinDevice } from '../../lib/pinDevice'
import { useInstall } from '../../lib/pwa'
import type { LoginResponse } from '../../lib/types'

interface Staff {
  id: number
  fullName: string
  roles: string[]
}

/**
 * Primera vez en un equipo: el empleado escribe el código del negocio (se lo da el dueño, viene en el WhatsApp con
 * su PIN) y el equipo queda recordado. Desde ahí solo toca su nombre y escribe su PIN, siempre el mismo.
 */
export function CodeJoin({ initialCode = '', onJoined, onCancel }: { initialCode?: string; onJoined: (d: PinDevice) => void; onCancel?: () => void }) {
  const [code, setCode] = useState(initialCode)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  async function submit(e?: FormEvent) {
    e?.preventDefault()
    setBusy(true)
    setError('')
    try {
      const r = await api<{ id: number; name: string; token: string; storeName: string }>('/auth/join', {
        body: { code: code.trim(), deviceName: guessDeviceName() },
      })
      const d: PinDevice = { id: r.id, token: r.token, name: r.name, storeName: r.storeName }
      setPinDevice(d)
      onJoined(d)
    } catch (err) {
      setError(err instanceof ApiError ? (err.fields.code ?? err.message) : 'No se pudo entrar')
    } finally {
      setBusy(false)
    }
  }

  // Desde el enlace del WhatsApp el código ya viene: se entra sin escribir nada (una sola vez, aunque el efecto se repita).
  const autoJoined = useRef(false)
  useEffect(() => {
    if (!initialCode || autoJoined.current) return
    autoJoined.current = true
    void submit()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  return (
    <form onSubmit={submit} className="space-y-4" noValidate>
      {error && <Banner>{error}</Banner>}
      <Field
        label="Código del negocio"
        value={code}
        onChange={(e) => setCode(e.target.value.toUpperCase())}
        placeholder="Ej: FOGO-7K2M"
        autoCapitalize="characters"
        autoComplete="off"
        hint="Te lo da el dueño del negocio. Solo lo escribes la primera vez en este equipo."
      />
      <Button type="submit" size="lg" className="w-full" loading={busy} disabled={code.replace(/[^a-z0-9]/gi, '').length < 6}>
        Continuar
      </Button>
      {onCancel && (
        <button type="button" onClick={onCancel} className="w-full text-center text-sm font-semibold text-primary hover:underline">
          Entrar con correo y contraseña
        </button>
      )}
    </form>
  )
}

/** Sugerencia de instalar la app (Android/PC con botón; iPhone con instrucciones). */
function InstallHint() {
  const { state, install } = useInstall()
  const [hidden, setHidden] = useState(false)
  if (hidden || state === 'instalada' || state === 'no') return null
  return (
    <div className="flex items-start gap-3 rounded-xl border border-line bg-canvas p-3 text-sm">
      <Icon name="install_mobile" className="mt-0.5 text-[20px] text-primary" />
      <div className="min-w-0 flex-1">
        <div className="font-semibold">Ponlo en tu pantalla de inicio</div>
        <div className="text-xs text-muted">
          {state === 'ios' ? 'Toca Compartir y luego "Agregar a inicio": abre como una app, sin buscar la página.' : 'Abre como una app, sin buscar la página cada vez.'}
        </div>
        {state === 'lista' && (
          <Button size="sm" className="mt-2" icon="add_to_home_screen" onClick={() => void install()}>
            Instalar
          </Button>
        )}
      </div>
      <button type="button" onClick={() => setHidden(true)} aria-label="Ahora no" className="text-muted">
        <Icon name="close" className="text-[18px]" />
      </button>
    </div>
  )
}

/**
 * Ingreso con PIN: "¿Quién eres?" con los nombres del equipo de trabajo y, al tocar uno, un teclado numérico grande.
 * Sirve igual en la tablet que se pasan los meseros, en el celular de cada uno o en la caja con turnos.
 */
export function PinLogin({ device, onSignedIn, onUseEmail }: { device: PinDevice; onSignedIn: (r: LoginResponse) => void; onUseEmail: () => void }) {
  const [staff, setStaff] = useState<Staff[] | null>(null)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [who, setWho] = useState<Staff | null>(null)
  const [pin, setPin] = useState('')
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    api<{ storeName: string; deviceName: string; staff: Staff[]; idleMinutes: number }>('/auth/device/staff', { body: { deviceToken: device.token } })
      .then((r) => {
        setStaff(r.staff)
        setPinDevice({ ...device, storeName: r.storeName, name: r.deviceName, idleMinutes: r.idleMinutes })
      })
      .catch((e) => {
        if (e instanceof ApiError && e.status === 401) {
          clearPinDevice()
          onUseEmail()
        } else setError(e instanceof ApiError ? e.message : 'No se pudo cargar el equipo de trabajo')
      })
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [device.token, onUseEmail])

  async function enter(p = pin) {
    if (!who || p.length < 4) return
    setBusy(true)
    setError('')
    try {
      const res = await api<LoginResponse>('/auth/pin-login', { body: { deviceToken: device.token, userId: who.id, pin: p } })
      setPinSession(true)
      onSignedIn(res)
    } catch (e) {
      setPin('')
      setError(e instanceof ApiError ? e.message : 'No se pudo entrar')
    } finally {
      setBusy(false)
    }
  }

  async function forgot() {
    if (!who) return
    setError('')
    try {
      await api('/auth/pin-forgot', { body: { deviceToken: device.token, userId: who.id } })
      setNotice(`Listo: le avisamos al dueño que ${who.fullName.split(' ')[0]} necesita un PIN nuevo.`)
    } catch (e) {
      setError(e instanceof ApiError ? e.message : 'No se pudo avisar')
    }
  }

  function press(k: string) {
    setError('')
    if (k === 'del') return setPin((p) => p.slice(0, -1))
    setPin((p) => (p.length >= 6 ? p : p + k))
  }

  function back() {
    setWho(null)
    setPin('')
    setError('')
    setNotice('')
  }

  useEffect(() => {
    if (!who) return
    const onKey = (e: KeyboardEvent) => {
      if (/^[0-9]$/.test(e.key)) press(e.key)
      else if (e.key === 'Backspace') press('del')
      else if (e.key === 'Enter') void enter()
      else if (e.key === 'Escape') back()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [who, pin])

  if (!staff && !error) return <Spinner />

  if (!who) {
    return (
      <div className="space-y-4">
        {error && <Banner>{error}</Banner>}
        <p className="text-sm font-semibold">¿Quién eres?</p>
        {staff && staff.length === 0 ? (
          <Banner tone="warning">Todavía nadie del equipo tiene PIN. El dueño los crea en Más → Empleados.</Banner>
        ) : (
          <div className="grid grid-cols-2 gap-2 sm:grid-cols-3">
            {(staff ?? []).map((s) => (
              <button
                key={s.id}
                type="button"
                onClick={() => (setWho(s), setPin(''), setError(''), setNotice(''))}
                className="flex flex-col items-center gap-1.5 rounded-2xl border border-line bg-card p-3 text-center shadow-tier1 hover:border-primary hover:bg-primary-tint"
              >
                <span className="flex h-12 w-12 items-center justify-center rounded-full bg-navy text-sm font-bold text-white">{initials(s.fullName)}</span>
                <span className="w-full truncate text-sm font-semibold">{s.fullName}</span>
                <span className="w-full truncate text-[11px] text-muted">{s.roles.join(', ')}</span>
              </button>
            ))}
          </div>
        )}
        <InstallHint />
        <button type="button" onClick={onUseEmail} className="w-full text-center text-sm font-semibold text-primary hover:underline">
          Entrar con correo y contraseña
        </button>
      </div>
    )
  }

  return (
    <div className="mx-auto max-w-xs space-y-4">
      <button type="button" onClick={back} className="flex items-center gap-1 text-sm font-semibold text-primary">
        <Icon name="arrow_back" className="text-[18px]" /> No soy {who.fullName.split(' ')[0]}
      </button>
      <div className="text-center">
        <span className="mx-auto flex h-14 w-14 items-center justify-center rounded-full bg-navy text-base font-bold text-white">{initials(who.fullName)}</span>
        <div className="mt-2 font-semibold">{who.fullName}</div>
        <div className="text-sm text-muted">Escribe tu PIN</div>
      </div>
      <div className="flex justify-center gap-2.5" aria-label={`${pin.length} números escritos`}>
        {Array.from({ length: Math.max(4, pin.length) }, (_, i) => (
          <span key={i} className={`h-3.5 w-3.5 rounded-full ${i < pin.length ? 'bg-ink' : 'bg-line'}`} />
        ))}
      </div>
      {error && <Banner>{error}</Banner>}
      {notice && <Banner tone="success">{notice}</Banner>}
      <div className="grid grid-cols-3 gap-2">
        {['1', '2', '3', '4', '5', '6', '7', '8', '9', 'del', '0', 'ok'].map((k) =>
          k === 'ok' ? (
            <Button key={k} size="lg" className="h-16" disabled={pin.length < 4} loading={busy} onClick={() => enter()} aria-label="Entrar">
              <Icon name="check" />
            </Button>
          ) : (
            <button
              key={k}
              type="button"
              disabled={busy}
              onClick={() => press(k)}
              aria-label={k === 'del' ? 'Borrar' : k}
              className="num flex h-16 items-center justify-center rounded-2xl border border-line bg-card text-2xl font-bold shadow-tier1 active:bg-primary-tint"
            >
              {k === 'del' ? <Icon name="backspace" /> : k}
            </button>
          ),
        )}
      </div>
      {!notice && (
        <button type="button" onClick={() => void forgot()} className="w-full text-center text-sm font-semibold text-primary hover:underline">
          Olvidé mi PIN
        </button>
      )}
    </div>
  )
}
