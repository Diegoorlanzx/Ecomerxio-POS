import { useCallback, useState, type FormEvent } from 'react'
import { Link, useLocation, useNavigate } from 'react-router-dom'
import { Banner, Button, Field, Icon, PasswordField } from '../../components/ui'
import { getPinDevice, setPinSession } from '../../lib/pinDevice'
import { CodeJoin, PinLogin } from './PinLogin'
import { api, ApiError } from '../../lib/api'
import { useAuth } from '../../lib/auth'
import type { LoginResponse } from '../../lib/types'
import AuthLayout from './AuthLayout'

export default function LoginPage() {
  const { signIn } = useAuth()
  const navigate = useNavigate()
  // Equipo del negocio autorizado: primero "¿Quién eres?" + PIN; el correo queda como segunda opción.
  const [device, setDevice] = useState(getPinDevice)
  const [useEmail, setUseEmail] = useState(false)
  // Enlace del WhatsApp del dueño: /login?codigo=FOGO-7K2M → este equipo entra con el código sin escribirlo.
  const linkCode = new URLSearchParams(useLocation().search).get('codigo') ?? ''
  const [joining, setJoining] = useState(!getPinDevice() && !!linkCode)
  const showEmail = useCallback(() => (setUseEmail(true), setDevice(getPinDevice())), [])
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState('')
  const [fields, setFields] = useState<Record<string, string>>({})
  const [loading, setLoading] = useState(false)

  async function submit(e: FormEvent) {
    e.preventDefault()
    setError('')
    setFields({})
    setLoading(true)
    try {
      const res = await api<LoginResponse>('/auth/login', { body: { email, password } })
      setPinSession(false)
      signIn(res)
      navigate('/', { replace: true })
    } catch (err) {
      if (err instanceof ApiError) {
        setError(err.message)
        setFields(err.fields)
      }
    } finally {
      setLoading(false)
    }
  }

  if (joining && !device) {
    return (
      <AuthLayout title="Entrar como empleado" subtitle="Escribe el código del negocio. Después solo tocas tu nombre y escribes tu PIN.">
        <CodeJoin
          initialCode={linkCode}
          onJoined={(d) => {
            setDevice(d)
            setJoining(false)
            setUseEmail(false)
          }}
          onCancel={() => setJoining(false)}
        />
      </AuthLayout>
    )
  }

  if (device && !useEmail) {
    return (
      <AuthLayout title={device.storeName} subtitle={`Toca tu nombre y escribe tu PIN · ${device.name}`}>
        <PinLogin
          device={device}
          onUseEmail={showEmail}
          onSignedIn={(res) => {
            signIn(res)
            navigate('/', { replace: true })
          }}
        />
      </AuthLayout>
    )
  }

  return (
    <AuthLayout title="Entra a tu tienda" subtitle="Usa el correo y la contraseña que te dio el dueño de la tienda.">
      {device ? (
        <button type="button" onClick={() => setUseEmail(false)} className="mb-4 flex w-full items-center justify-center gap-2 rounded-xl bg-primary-tint py-3 text-sm font-bold text-primary-active">
          <Icon name="dialpad" className="text-[20px]" /> Entrar con PIN en este equipo
        </button>
      ) : (
        <button type="button" onClick={() => setJoining(true)} className="mb-4 flex w-full items-center justify-center gap-2 rounded-xl bg-primary-tint py-3 text-sm font-bold text-primary-active">
          <Icon name="badge" className="text-[20px]" /> Soy empleado: entrar con mi PIN
        </button>
      )}
      <form onSubmit={submit} className="space-y-4" noValidate>
        {error && <Banner>{error}</Banner>}
        <Field label="Correo" type="email" autoComplete="email" value={email} onChange={(e) => setEmail(e.target.value)} error={fields.email} required />
        <PasswordField
          label="Contraseña"
          autoComplete="current-password"
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          error={fields.password}
          required
        />
        <div className="flex justify-end">
          <Link to="/recuperar" className="text-sm font-semibold text-primary hover:underline">
            ¿Olvidaste tu contraseña?
          </Link>
        </div>
        <Button type="submit" size="lg" className="w-full" loading={loading}>
          Entrar
        </Button>
      </form>
      <p className="mt-8 text-center text-sm text-muted">
        ¿Tienes una tienda nueva?{' '}
        <Link to="/registro" className="font-semibold text-primary hover:underline">
          Crea tu cuenta
        </Link>
      </p>
    </AuthLayout>
  )
}
