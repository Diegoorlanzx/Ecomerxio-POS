/**
 * Equipo del negocio donde se entra con PIN (tablet de meseros, celular de un mesero, computador de la caja…). El
 * código lo entrega el servidor una sola vez, cuando el empleado escribe el código del negocio o el dueño autoriza el
 * equipo, y queda guardado aquí; quitarlo desde Empleados lo deja sin efecto.
 */
export interface PinDevice {
  id: number
  token: string
  name: string
  storeName: string
  /** Minutos sin uso tras los que se vuelve a "¿Quién eres?" (0 = nunca). Lo manda el servidor con la lista de nombres. */
  idleMinutes?: number
}

const KEY = 'tp_device'
/** Marca que la sesión abierta en este equipo empezó con PIN (para volver a "¿Quién eres?" si queda quieto). */
const PIN_SESSION = 'tp_pin_session'

export function getPinDevice(): PinDevice | null {
  try {
    const raw = localStorage.getItem(KEY)
    return raw ? (JSON.parse(raw) as PinDevice) : null
  } catch {
    return null
  }
}

export function setPinDevice(d: PinDevice) {
  try {
    localStorage.setItem(KEY, JSON.stringify(d))
  } catch {
    /* sin almacenamiento: el equipo no queda recordado */
  }
}

export function clearPinDevice() {
  try {
    localStorage.removeItem(KEY)
  } catch {
    /* nada que borrar */
  }
}

export function setPinSession(on: boolean) {
  try {
    if (on) localStorage.setItem(PIN_SESSION, '1')
    else localStorage.removeItem(PIN_SESSION)
  } catch {
    /* sin almacenamiento: no se aplica el cierre por inactividad */
  }
}

export function isPinSession(): boolean {
  try {
    return localStorage.getItem(PIN_SESSION) === '1'
  } catch {
    return false
  }
}

/** Nombre con el que este equipo aparece en la lista del dueño ("Celular Android", "iPad", "Computador Windows"…). */
export function guessDeviceName(): string {
  const ua = navigator.userAgent
  const touch = navigator.maxTouchPoints > 1
  if (/ipad/i.test(ua) || (navigator.platform === 'MacIntel' && touch)) return 'iPad'
  if (/iphone/i.test(ua)) return 'iPhone'
  if (/android/i.test(ua)) return /mobile/i.test(ua) ? 'Celular Android' : 'Tablet Android'
  if (/windows/i.test(ua)) return 'Computador Windows'
  if (/mac os/i.test(ua)) return 'Mac'
  if (/linux/i.test(ua)) return 'Computador Linux'
  return 'Equipo'
}
