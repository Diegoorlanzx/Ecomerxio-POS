/**
 * Báscula: etiquetas de balanza (EAN-13 que empieza por 2) y lectura de peso por puerto serial.
 * La lectura de etiquetas es igual a la del servidor y funciona sin internet con los ajustes guardados.
 */
import type { PosProduct, StoreSettings } from './posTypes'

/** Dígito de control EAN-13 de los primeros 12 dígitos. */
export function ean13Check(first12: string): number {
  let sum = 0
  for (let i = 0; i < 12; i++) sum += Number(first12[i]) * (i % 2 === 0 ? 1 : 3)
  return (10 - (sum % 10)) % 10
}

export interface ScaleHit {
  product: PosProduct
  presentationId: number
  quantity: number
  total: number
}

type ScaleSettings = Pick<StoreSettings, 'scalePrefixes' | 'scaleMode' | 'scalePluDigits'>

/** Lee una etiqueta de balanza contra el catálogo local. null si el código no es de balanza. */
export function parseScaleCode(code: string, settings: ScaleSettings, catalog: PosProduct[]): ScaleHit | { error: string } | null {
  const c = code.trim()
  if (!/^\d{13}$/.test(c)) return null
  const prefixes = (settings.scalePrefixes || '20,21,22,23,24,25,26,27,28,29').split(',')
  if (!prefixes.includes(c.slice(0, 2))) return null
  if (ean13Check(c.slice(0, 12)) !== Number(c[12])) return { error: `El código ${c} está mal leído. Vuelve a escanearlo.` }
  const n = settings.scalePluDigits || 5
  const plu = c.slice(2, 2 + n).replace(/^0+(?=\d)/, '')
  const value = Number(c.slice(2 + n, 12))
  const product = catalog.find((p) => p.plu === plu)
  if (!product) return { error: `Ningún producto tiene el código de báscula ${plu}` }
  const base = product.presentations.find((x) => x.isBase) ?? product.presentations[0]
  if (!base) return { error: `${product.name} no tiene precio` }
  let quantity: number
  let total: number
  if (settings.scaleMode === 'PRECIO') {
    total = value
    quantity = base.price > 0 ? Math.round((value / base.price) * 1000) / 1000 : 1
  } else {
    quantity = ['KILOGRAMO', 'LIBRA', 'LITRO', 'METRO'].includes(product.unit) ? value / 1000 : value
    total = Math.round(quantity * base.price)
  }
  if (!(quantity > 0)) return { error: 'La etiqueta no trae cantidad' }
  return { product, presentationId: base.id, quantity, total }
}

/** Arma el código EAN-13 de una etiqueta (para imprimirla desde la app). */
export function buildScaleCode(prefix: string, plu: string, value: number, pluDigits: number): string {
  const valueDigits = 10 - pluDigits
  const v = String(Math.round(value)).padStart(valueDigits, '0').slice(-valueDigits)
  const first12 = prefix + plu.padStart(pluDigits, '0').slice(-pluDigits) + v
  return first12 + ean13Check(first12)
}

// ---------------- Código de barras EAN-13 en SVG ----------------

const L = ['0001101', '0011001', '0010011', '0111101', '0100011', '0110001', '0101111', '0111011', '0110111', '0001011']
const G = ['0100111', '0110011', '0011011', '0100001', '0011101', '0111001', '0000101', '0010001', '0001001', '0010111']
const R = ['1110010', '1100110', '1101100', '1000010', '1011100', '1001110', '1010000', '1000100', '1001000', '1110100']
const PARITY = ['LLLLLL', 'LLGLGG', 'LLGGLG', 'LLGGGL', 'LGLLGG', 'LGGLLG', 'LGGGLL', 'LGLGLG', 'LGLGGL', 'LGGLGL']

/** Barras (1 = negra) de un EAN-13 válido: 95 módulos. */
export function ean13Bars(code: string): string {
  const d = code.split('').map(Number)
  const parity = PARITY[d[0]!]!
  let bits = '101'
  for (let i = 1; i <= 6; i++) bits += (parity[i - 1] === 'L' ? L : G)[d[i]!]
  bits += '01010'
  for (let i = 7; i <= 12; i++) bits += R[d[i]!]
  return bits + '101'
}

// ---------------- Báscula por puerto serial (Web Serial) ----------------

interface SerialOptions {
  baudRate: number
  dataBits: 7 | 8
  parity: 'none' | 'even' | 'odd'
  stopBits: 1 | 2
}

interface SerialPortLike {
  open(o: SerialOptions & { bufferSize?: number }): Promise<void>
  close(): Promise<void>
  readable: ReadableStream<Uint8Array> | null
  writable: WritableStream<Uint8Array> | null
  getInfo(): { usbVendorId?: number; usbProductId?: number }
}

interface SerialLike {
  requestPort(o?: object): Promise<SerialPortLike>
  getPorts(): Promise<SerialPortLike[]>
  addEventListener?(type: 'connect' | 'disconnect', cb: (e: Event) => void): void
}

/** Báscula configurada en ESTE computador: cuál es (identificador USB) y a qué velocidad habla. */
export interface ScaleConfig extends SerialOptions {
  usbVendorId?: number
  usbProductId?: number
}

const KEY = 'tp_scale'

/** Velocidades que se prueban al detectar, de la más común a la menos común en básculas de mostrador. */
const CANDIDATES: SerialOptions[] = [
  { baudRate: 9600, dataBits: 8, parity: 'none', stopBits: 1 },
  { baudRate: 4800, dataBits: 8, parity: 'none', stopBits: 1 },
  { baudRate: 2400, dataBits: 8, parity: 'none', stopBits: 1 },
  { baudRate: 9600, dataBits: 7, parity: 'even', stopBits: 1 },
  { baudRate: 19200, dataBits: 8, parity: 'none', stopBits: 1 },
  { baudRate: 1200, dataBits: 8, parity: 'none', stopBits: 1 },
  { baudRate: 4800, dataBits: 7, parity: 'even', stopBits: 1 },
  { baudRate: 2400, dataBits: 7, parity: 'even', stopBits: 1 },
]

export function scaleSupported(): boolean {
  return typeof navigator !== 'undefined' && 'serial' in navigator
}

function serialApi(): SerialLike {
  return (navigator as unknown as { serial: SerialLike }).serial
}

export function loadScaleConfig(): ScaleConfig | null {
  try {
    const raw = localStorage.getItem(KEY)
    return raw ? (JSON.parse(raw) as ScaleConfig) : null
  } catch {
    return null
  }
}

function saveScaleConfig(c: ScaleConfig) {
  try {
    localStorage.setItem(KEY, JSON.stringify(c))
  } catch {
    /* sin almacenamiento: se vuelve a detectar la próxima vez */
  }
}

/** Olvida la báscula de este computador: la próxima lectura pregunta cuál es y detecta la velocidad. */
export function forgetScale() {
  void closeLive()
  try {
    localStorage.removeItem(KEY)
  } catch {
    /* nada que olvidar */
  }
}

export function describeScale(c: ScaleConfig | null): string {
  if (!c) return 'Sin configurar'
  const frame = `${c.dataBits}${c.parity === 'none' ? 'N' : c.parity === 'even' ? 'E' : 'O'}${c.stopBits}`
  return `${c.baudRate} baudios · ${frame}`
}

/**
 * Error de lectura con su causa. GARBLED = llega basura (otra velocidad); UNREADABLE = llega texto legible que no
 * trae un peso reconocible. `sample` = lo que llegó, para diagnosticar el formato de la báscula.
 */
type ScaleErrorKind = 'NO_DATA' | 'GARBLED' | 'UNREADABLE' | 'NO_PORT' | 'LOST' | 'BUSY'

export class ScaleError extends Error {
  readonly kind: ScaleErrorKind
  readonly sample?: string
  constructor(message: string, kind: ScaleErrorKind, sample?: string) {
    super(message)
    this.kind = kind
    this.sample = sample
  }
}

/** Muestra legible de bytes: el texto con los de control como <02>, <0D>… */
export function bytesSample(bytes: number[]): string {
  return bytes
    .slice(-60)
    .map((b) => (b >= 0x20 && b <= 0x7e ? String.fromCharCode(b) : `<${b.toString(16).toUpperCase().padStart(2, '0')}>`))
    .join('')
}

/**
 * El puerto de la báscula: el que se guardó en este computador (por su identificador USB) entre los que el
 * navegador ya autorizó. Solo pregunta si no hay ninguno autorizado o si se pide cambiar de báscula.
 */
async function scalePort(saved: ScaleConfig | null, choose: boolean): Promise<SerialPortLike> {
  const serial = serialApi()
  watchSerial()
  if (!choose) {
    // La conexión que ya está abierta es la báscula: no se vuelve a buscar.
    if (live && !live.lost) return live.port
    const known = await serial.getPorts().catch(() => [] as SerialPortLike[])
    const same =
      saved?.usbVendorId != null
        ? known.find((p) => p.getInfo().usbVendorId === saved.usbVendorId && p.getInfo().usbProductId === saved.usbProductId)
        : undefined
    const port = same ?? known[known.length - 1]
    if (port) return port
  }
  try {
    return await serial.requestPort()
  } catch (e) {
    // Sin un toque reciente el navegador no deja mostrar la lista de puertos (pasa si la báscula se desconectó y
    // Windows la volvió a conectar como un equipo nuevo).
    if ((e as Error)?.name === 'SecurityError') {
      throw new ScaleError('La báscula se desconectó. Toca «Volver a pesar» y elígela otra vez en la lista.', 'NO_PORT')
    }
    throw new ScaleError('No se eligió la báscula.', 'NO_PORT')
  }
}

// ---------------- Conexión que se mantiene abierta ----------------
//
// Antes se abría y cerraba el puerto en cada pesada. Al cerrar, Windows baja la señal DTR y muchas básculas USB (y
// adaptadores USB-serial baratos) se reinician y se vuelven a conectar como un equipo "nuevo": el navegador pierde el
// permiso y la báscula "desaparece" después de la primera pesada. Ahora el puerto se abre una vez, se lee en segundo
// plano y cada pesada toma solo lo que llega después de pedirla.

interface Live {
  port: SerialPortLike
  opts: SerialOptions
  /** Bytes que llegaron desde la última vez que se tomaron. */
  buf: number[]
  glitches: number
  lost: boolean
  reader: ReadableStreamDefaultReader<Uint8Array> | null
  loop: Promise<void>
  wake: (() => void) | null
}

let live: Live | null = null
/** Hay una pesada en curso en esta pestaña: no se suelta la báscula aunque otra pestaña la pida. */
let busy = false
let watching = false
const channel = typeof BroadcastChannel !== 'undefined' ? new BroadcastChannel('tp-scale') : null

const sleep = (ms: number) => new Promise<void>((r) => setTimeout(r, ms))
const sameOpts = (a: SerialOptions, b: SerialOptions) =>
  a.baudRate === b.baudRate && a.dataBits === b.dataBits && a.parity === b.parity && a.stopBits === b.stopBits

/** Escucha cuando la báscula se desconecta y cuando otra pestaña del POS la necesita. */
function watchSerial() {
  if (watching) return
  watching = true
  serialApi().addEventListener?.('disconnect', (e) => {
    if (live && (e.target as unknown) === live.port) {
      live.lost = true
      live.wake?.()
      void closeLive()
    }
  })
  channel?.addEventListener('message', (e) => {
    if (e.data === 'release' && live && !busy) void closeLive()
  })
}

/** Lee todo lo que manda la báscula mientras la conexión esté abierta. */
async function pump(l: Live) {
  while (!l.lost && l.port.readable) {
    const reader = l.port.readable.getReader()
    l.reader = reader
    try {
      for (;;) {
        const { value, done } = await reader.read()
        if (done) {
          l.lost = true
          break
        }
        if (value) for (const b of value) l.buf.push(b)
        if (l.buf.length > 600) l.buf = l.buf.slice(-300)
        l.wake?.()
      }
    } catch (e) {
      // Framing, paridad o "break": la báscula habla a otra velocidad; el puerto sigue abierto y se sigue leyendo.
      // Cualquier otro error (cable desconectado) termina la conexión.
      const what = `${(e as Error)?.name ?? ''} ${(e as Error)?.message ?? ''}`
      if (/Framing|Parity|Break|Buffer/i.test(what)) l.glitches++
      else l.lost = true
    } finally {
      l.reader = null
      try {
        reader.releaseLock()
      } catch {
        /* ya liberado */
      }
      l.wake?.()
    }
  }
  l.lost = true
  l.wake?.()
}

async function closeLive() {
  const l = live
  if (!l) return
  live = null
  l.lost = true
  await l.reader?.cancel().catch(() => {})
  await l.loop.catch(() => {})
  await l.port.close().catch(() => {})
}

async function openPort(port: SerialPortLike, opts: SerialOptions) {
  for (let attempt = 0; attempt < 3; attempt++) {
    try {
      await port.open({ ...opts, bufferSize: 4096 })
      return
    } catch (e) {
      if ((e as Error)?.name === 'InvalidStateError') {
        // Quedó abierto de antes: se cierra y se vuelve a abrir.
        await port.close().catch(() => {})
      } else if (attempt === 0) {
        // Ocupado: puede tenerlo abierto otra pestaña del POS; se le pide que lo suelte.
        channel?.postMessage('release')
      }
      await sleep(attempt === 0 ? 700 : 1500)
    }
  }
  throw new ScaleError(
    'No se pudo abrir la báscula: la está usando otra pestaña u otro programa, o se acaba de desconectar. Cierra las otras pestañas del POS, revisa el cable y vuelve a pesar.',
    'BUSY',
  )
}

/** La conexión abierta con esa báscula y esa velocidad; si hay otra, la cierra primero. */
async function openLive(port: SerialPortLike, opts: SerialOptions): Promise<Live> {
  if (live && live.port === port && !live.lost && sameOpts(live.opts, opts)) return live
  const hadOther = !!live
  await closeLive()
  if (hadOther) await sleep(150)
  await openPort(port, opts)
  const l: Live = { port, opts, buf: [], glitches: 0, lost: false, reader: null, loop: Promise.resolve(), wake: null }
  l.loop = pump(l)
  live = l
  return l
}

/** Espera datos nuevos de la báscula, como mucho `ms`. */
function waitData(l: Live, ms: number): Promise<void> {
  if (l.buf.length || l.lost) return Promise.resolve()
  return new Promise((resolve) => {
    const done = () => {
      clearTimeout(t)
      l.wake = null
      resolve()
    }
    const t = setTimeout(done, ms)
    l.wake = done
  })
}

/** Algunas básculas solo mandan el peso cuando se les pide. Sin quedarse esperando si no lo acepta. */
async function askWeight(port: SerialPortLike) {
  if (!port.writable || port.writable.locked) return
  const w = port.writable.getWriter()
  try {
    await Promise.race([w.write(new TextEncoder().encode('\x05W\r\n')), sleep(500)])
  } catch {
    /* no acepta pedidos: se espera que mande solo */
  } finally {
    w.releaseLock()
  }
}

/** Lo que manda la báscula: el peso y, en las básculas que calculan precio, el precio por kilo y el total. */
export interface ScaleReading {
  kg: number
  /** Precio por kilo que tiene la báscula (solo si lo manda). */
  unitPrice?: number
  /** Valor a cobrar que calculó la báscula (solo si lo manda). */
  total?: number
}

/** Pesos colombianos escritos por la báscula: "18000", "18.000", "18,000.00", "22500,00". */
export function parseMoney(raw: string): number | null {
  const t = raw.replace(/[^\d.,]/g, '')
  if (!t || !/\d/.test(t)) return null
  let n: string
  const lastDot = t.lastIndexOf('.')
  const lastComma = t.lastIndexOf(',')
  if (lastDot >= 0 && lastComma >= 0) {
    // El último separador es el decimal; el otro, de miles.
    const dec = lastDot > lastComma ? '.' : ','
    n = t.split(dec === '.' ? ',' : '.').join('').replace(dec, '.')
  } else if (lastDot >= 0 || lastComma >= 0) {
    const parts = t.split(lastDot >= 0 ? '.' : ',')
    // "18.000" o "1.250.000" = miles; "18000.50" = decimales.
    n = parts.length > 2 || parts[parts.length - 1]!.length === 3 ? parts.join('') : parts.join('.')
  } else n = t
  const v = Number(n)
  return Number.isFinite(v) && v >= 0 ? v : null
}

const PRICE_RE = /(?:\bP\.?U\.?|\bU\.?P\.?|\bP\b|PRECIO|PRICE|UNIT|\$\s*\/\s*kg)\s*[:=]?\s*\$?\s*(\d[\d.,]*)/i
const TOTAL_RE = /(?:\bT\b|TOTAL|IMPORTE|\bIMP\b|AMOUNT|VALOR|\bTP\b)\s*[:=]?\s*\$?\s*(\d[\d.,]*)/i

/**
 * Peso, precio por kilo y total de un mensaje (o varios juntos) de la báscula. El precio y el total solo se toman
 * cuando vienen rotulados (P:, PRECIO, U.P., TOTAL, IMPORTE…), para no confundirlos con el peso.
 */
export function parseScaleMessage(text: string): { kg: number | null; unitPrice?: number; total?: number } {
  const rest = text.replace(PRICE_RE, ' ').replace(TOTAL_RE, ' ')
  // El peso: primero un número con su unidad; si no hay, el formato de siempre (sin precio ni total).
  const withUnit = rest.match(/(\d+(?:[.,]\d+)?)\s*(kg|g|lb)\b/i)
  let kg: number | null
  if (withUnit) {
    if (/\bUS\b|unstable/i.test(text)) kg = null
    else {
      const n = Number(withUnit[1]!.replace(',', '.'))
      const u = withUnit[2]!.toLowerCase()
      kg = !Number.isFinite(n) ? null : u === 'g' ? n / 1000 : u === 'lb' ? n * 0.453592 : n
    }
  } else kg = parseWeightLine(rest)
  const pm = text.match(PRICE_RE)
  const tm = text.match(TOTAL_RE)
  const unitPrice = pm ? parseMoney(pm[1]!) : null
  const total = tm ? parseMoney(tm[1]!) : null
  return { kg, unitPrice: unitPrice || undefined, total: total || undefined }
}

/**
 * Kilos de un mensaje de la báscula. Formatos aceptados:
 * - texto con unidad o sin ella: "ST,GS,  1.250kg", "  1,250 kg", "1250 g", "W: 0.875 kg P: 18000"
 * - "=" con los dígitos al revés (básculas de mostrador chinas): "=052.100" = 1,250 kg
 * null si no trae un peso estable.
 */
export function parseWeightLine(line: string): number | null {
  if (/\bUS\b|unstable/i.test(line)) return null // peso moviéndose: se espera el estable
  const rev = line.match(/^\s*=\s*([\d.]+)/)
  if (rev) {
    const n = Number(rev[1]!.split('').reverse().join(''))
    return Number.isFinite(n) && n >= 0 ? n : null
  }
  const m = line.match(/(\d+(?:[.,]\d+)?)\s*(kg|g|lb)?\b/i)
  if (!m) return null
  // Un número entero sin unidad (p. ej. "001250") es ambiguo: no se adivina.
  if (!m[2] && !/[.,]/.test(m[1]!)) return null
  const n = Number(m[1]!.replace(',', '.'))
  if (!Number.isFinite(n) || n < 0) return null
  const unit = (m[2] ?? 'kg').toLowerCase()
  return unit === 'g' ? n / 1000 : unit === 'lb' ? n * 0.453592 : n
}

/** Proporción de bytes legibles (sin contar los de control, que muchas básculas usan para separar). */
function readableRatio(bytes: number[]): number {
  const data = bytes.filter((b) => b >= 0x20)
  return data.length ? data.filter((b) => b <= 0x7e).length / data.length : 1
}

/** Mensajes completos: lo que queda entre bytes de control (CR, LF, STX, ETX…). El último puede venir cortado. */
function messages(bytes: number[]): { done: string[]; tail: string } {
  const parts: string[] = []
  let cur = ''
  for (const b of bytes) {
    if (b < 0x20) {
      if (cur.trim()) parts.push(cur)
      cur = ''
    } else cur += String.fromCharCode(b)
  }
  return { done: parts, tail: cur }
}

/** Espera un peso en la conexión abierta (la abre si hace falta). Solo cuenta lo que llega después de pedirlo. */
async function readOnce(port: SerialPortLike, opts: SerialOptions, timeoutMs: number): Promise<ScaleReading> {
  const l = await openLive(port, opts)
  busy = true
  // Lo que llegó antes de pedir el peso es viejo (el producto anterior): se descarta.
  l.buf = []
  l.glitches = 0
  const start = Date.now()
  const deadline = start + timeoutMs
  let bytes: number[] = []
  let seen = 0
  let polled = false
  // Peso encontrado: se escucha un momento más por si el precio y el total llegan en las líneas siguientes.
  let found: ScaleReading | null = null
  let foundAt = 0
  try {
    while (Date.now() < deadline) {
      if (found && (Date.now() - foundAt > 350 || (found.unitPrice && found.total))) return found
      if (l.lost) {
        if (found) return found
        throw new ScaleError('La báscula se desconectó. Revisa el cable USB y vuelve a pesar.', 'LOST')
      }
      if (!polled && !seen && Date.now() - start > 700) {
        polled = true
        await askWeight(port)
      }
      await waitData(l, Math.max(50, Math.min(300, deadline - Date.now())))
      if (!l.buf.length) continue
      const chunk = l.buf
      l.buf = []
      seen += chunk.length
      for (const b of chunk) bytes.push(b)
      if (bytes.length > 400) bytes = bytes.slice(-200)
      const { done, tail } = messages(bytes)
      // El último pedazo puede venir cortado: se lee solo si termina en la unidad.
      if (/(kg|g|lb)\s*$/i.test(tail)) done.push(tail)
      for (const msg of done.reverse()) {
        const ok = msg.replace(/[^\x20-\x7e]/g, '').length / msg.length > 0.9
        if (!ok) continue
        const r = parseScaleMessage(msg)
        if (r.kg !== null && !found) {
          found = { kg: r.kg }
          foundAt = Date.now()
        }
        if (found) {
          if (r.unitPrice && !found.unitPrice) found.unitPrice = r.unitPrice
          if (r.total && !found.total) found.total = r.total
        }
      }
      // Lo ya leído no se vuelve a revisar: se esperan solo las líneas nuevas.
      if (found) bytes = /(kg|g|lb)\s*$/i.test(tail) ? [] : [...tail].map((c) => c.charCodeAt(0))
    }
  } finally {
    busy = false
  }
  if (found) return found
  const glitches = l.glitches
  const sample = bytes.length ? bytesSample(bytes) : undefined
  if (!bytes.length && !glitches) throw new ScaleError('La báscula no envió un peso. Si está en reposo (pantalla apagada), despiértala tocando un botón o poniendo el producto encima, y vuelve a pesar.', 'NO_DATA')
  if (glitches > 0 || readableRatio(bytes) < 0.9) throw new ScaleError('La báscula manda datos a otra velocidad.', 'GARBLED', sample)
  throw new ScaleError('La báscula manda datos legibles, pero sin un peso reconocible.', 'UNREADABLE', sample)
}

/**
 * Prueba las velocidades comunes hasta que la báscula entregue un peso legible y guarda la que sirvió (y cuál
 * báscula es) para este computador. `choose` = preguntar de nuevo cuál es la báscula.
 */
export async function detectScale(choose = false, onTry?: (label: string) => void): Promise<{ kg: number; reading: ScaleReading; config: ScaleConfig }> {
  const port = await scalePort(choose ? null : loadScaleConfig(), choose)
  const info = port.getInfo()
  let garbled: ScaleError | null = null
  let readable: (ScaleError & { at: string }) | null = null
  for (const opts of CANDIDATES) {
    onTry?.(describeScale(opts))
    try {
      const reading = await readOnce(port, opts, 1800)
      const config: ScaleConfig = { ...opts, usbVendorId: info.usbVendorId, usbProductId: info.usbProductId }
      saveScaleConfig(config)
      return { kg: reading.kg, reading, config }
    } catch (e) {
      if (!(e instanceof ScaleError) || e.kind === 'LOST' || e.kind === 'BUSY') throw e
      if (e.kind === 'UNREADABLE' && !readable) readable = Object.assign(e, { at: describeScale(opts) })
      if (e.kind === 'GARBLED' && !garbled) garbled = e
    }
  }
  if (readable) {
    throw new ScaleError(
      `A ${readable.at} la báscula manda texto legible, pero el POS no reconoce el peso en él. Mándale a soporte una foto de lo que llegó.`,
      'UNREADABLE',
      readable.sample,
    )
  }
  if (garbled) {
    throw new ScaleError(
      'La báscula envía datos pero no se entienden a ninguna velocidad. Revisa en su manual la configuración de la salida RS-232.',
      'GARBLED',
      garbled.sample,
    )
  }
  throw new ScaleError(
    'La báscula no envió ningún dato. Revisa el cable, que esté encendida y que tenga activada la salida de datos (RS-232) en su menú.',
    'NO_DATA',
  )
}

/**
 * Peso en kilogramos de la báscula configurada en este computador, sin preguntar cuál es. La primera vez (o si la
 * velocidad guardada deja de servir) detecta sola la velocidad y la guarda.
 */
export async function readScaleWeight(): Promise<number> {
  return (await readScale()).kg
}

/** Peso y, si la báscula los manda, precio por kilo y total. */
export async function readScale(): Promise<ScaleReading> {
  const saved = loadScaleConfig()
  if (!saved) return (await detectScale()).reading
  const port = await scalePort(saved, false)
  try {
    return await readOnce(port, saved, 3000)
  } catch (e) {
    if (e instanceof ScaleError && e.kind === 'LOST') {
      // Se desconectó y volvió a conectarse (el navegador la ve como otro puerto): se busca otra vez y se reintenta.
      await sleep(1000)
      return await readOnce(await scalePort(saved, false), saved, 3000)
    }
    if (e instanceof ScaleError && e.kind === 'GARBLED') return (await detectScale()).reading
    throw e
  }
}
