import { useEffect, useRef } from 'react'
import { useLocation, useNavigate } from 'react-router-dom'
import { useAuth } from '../lib/auth'
import { pendingCount } from '../lib/offline/queue'
import { getPinDevice, isPinSession, setPinSession } from '../lib/pinDevice'

const EVENTS = ['pointerdown', 'keydown', 'touchstart', 'wheel'] as const

/**
 * Quien entró con PIN vuelve a "¿Quién eres?" si el equipo queda quieto los minutos que fijó el dueño (2 por defecto):
 * así nadie pide platos a nombre del mesero anterior. No aplica a la pantalla de cocina (está quieta a propósito) ni
 * cierra mientras haya ventas sin enviar.
 */
export function PinIdleLock() {
  const { me, signOut } = useAuth()
  const navigate = useNavigate()
  const { pathname } = useLocation()
  const path = useRef(pathname)
  path.current = pathname

  useEffect(() => {
    if (!me || !isPinSession()) return
    const minutes = getPinDevice()?.idleMinutes ?? 2
    if (!minutes) return
    let last = Date.now()
    let closing = false
    const bump = () => {
      last = Date.now()
    }
    EVENTS.forEach((e) => window.addEventListener(e, bump, { passive: true }))
    const timer = window.setInterval(async () => {
      if (closing || Date.now() - last < minutes * 60_000) return
      if (path.current.startsWith('/cocina') || (await pendingCount(me.tenant.id)) > 0) return bump()
      closing = true
      await signOut()
      setPinSession(false)
      navigate('/login', { replace: true })
    }, 10_000)
    return () => {
      EVENTS.forEach((e) => window.removeEventListener(e, bump))
      window.clearInterval(timer)
    }
  }, [me, signOut, navigate])

  return null
}
