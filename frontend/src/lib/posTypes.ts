export type Num = number

export interface Category {
  id: number
  parentId?: number
  name: string
  icon?: string
  sortOrder: number
  active: boolean
  productCount: number
}

export interface PresentationDto {
  id?: number
  name: string
  factor: Num
  barcode?: string
  price: Num
  minPrice: Num
  isBase: boolean
  active?: boolean
  marginPct?: Num
}

export type StockStatus = 'AGOTADO' | 'BAJO' | 'NORMAL' | 'EXCESO'

export interface ProductDto {
  id: number
  sku: string
  name: string
  description?: string
  brand?: string
  photo?: string
  categoryId?: number
  categoryName?: string
  unit: string
  trackStock: boolean
  stock: Num
  stockStatus: StockStatus
  cost?: Num
  lastCost?: Num
  stockMin: Num
  stockMax: Num
  safetyStock: Num
  taxName: string
  taxRate: Num
  fixedTax: Num
  status: 'ACTIVE' | 'DISCONTINUED'
  favorite: boolean
  presentations: PresentationDto[]
  stockValue?: Num
  trackLots: boolean
  createdAt: string
  updatedAt: string
  productType: ProductType
  parentId?: number
  parentName?: string
  variantLabel?: string
  variantValues?: Record<string, string>
  variantOptions?: VariantOption[]
  trackSerials: boolean
  warrantyMonths: number
  plu?: string
  variants?: VariantDto[]
  components?: ComponentDto[]
  /** Unidades apartadas por pedidos en línea aceptados. */
  reserved?: Num
  onlineVisible?: boolean
  /** EXENTO o EXCLUIDO con tarifa 0 (facturación electrónica). */
  taxClass?: string | null
  /** Droguería: registro INVIMA, principio activo, si exige fórmula y si es de control especial. */
  invimaCode?: string | null
  activeIngredient?: string | null
  requiresPrescription?: boolean
  controlled?: boolean
  /** Agro: registro ICA. Licorera/tienda: solo mayores de edad. Gimnasio: días de membresía que da. */
  icaCode?: string | null
  adultsOnly?: boolean
  membershipDays?: number | null
  /** Vino del catálogo de productos: PENDIENTE = la tienda aún no lo revisa; REVISADO; sin valor = lo creó la tienda. */
  catalogReview?: 'PENDIENTE' | 'REVISADO' | null
}

/** SIMPLE, PADRE (agrupa variantes), VARIANTE (talla/color de un padre) o COMBO (descuenta sus componentes). */
export type ProductType = 'SIMPLE' | 'PADRE' | 'VARIANTE' | 'COMBO'

export interface VariantOption {
  name: string
  values: string[]
}

export interface VariantDto {
  id: number
  sku: string
  label: string
  values: Record<string, string>
  presentationId?: number
  barcode?: string
  price?: Num
  cost?: Num
  stock: Num
  stockStatus: StockStatus
  status: 'ACTIVE' | 'DISCONTINUED'
}

export interface ComponentDto {
  productId: number
  sku: string
  name: string
  unit: string
  quantity: Num
  unitCost?: Num
  stock: Num
  trackStock: boolean
  /** Receta: % de merma (lo que se pierde al preparar). */
  wastePct?: Num
}

export interface ScaleCode {
  code: string
  plu: string
  productId: number
  productName: string
  presentationId: number
  quantity: Num
  price: Num
  total: Num
  mode: 'PESO' | 'PRECIO'
}

export interface SerialDto {
  id: number
  productId: number
  productName: string
  serial: string
  status: 'EN_STOCK' | 'VENDIDO' | 'DEFECTUOSO'
  unitCost?: Num
  saleId?: number
  saleNumber?: number
  customerId?: number
  customerName?: string
  soldAt?: string
  warrantyUntil?: string
  inWarranty: boolean
  notes?: string
  createdAt: string
  updatedAt: string
}

export interface ModuleInfo {
  code: string
  name: string
  description: string
  available: boolean
}

export interface BusinessProfile {
  code: string
  name: string
  description: string
  icon: string
  modules: string[]
}

export interface ModulesDto {
  businessType: string
  enabled: string[]
  modules: ModuleInfo[]
  profiles: BusinessProfile[]
  scalePrefixes: string
  scaleMode: 'PESO' | 'PRECIO'
  scalePluDigits: number
  productPhotos: boolean
  /** Los productos nuevos (sin precios) ayudan al catálogo compartido de Ecomerxio. */
  shareCatalog?: boolean
  /** Al registrar un producto, el catálogo sugiere nombre, código y marca. Apagado = todo a mano. */
  catalogSuggestions?: boolean
}

export interface Page<T> {
  items: T[]
  total: number
  page: number
  pages: number
}

export interface PosPresentation {
  id: number
  name: string
  factor: Num
  barcode?: string
  price: Num
  minPrice: Num
  isBase: boolean
}

/** Existencia de un producto: lo que la caja refresca después de vender (sin bajar el catálogo con sus fotos). */
export interface PosStock {
  id: number
  stock: Num
  stockStatus: StockStatus
}

export interface PosProduct {
  id: number
  sku: string
  name: string
  brand?: string
  photo?: string
  categoryId?: number
  unit: string
  trackStock: boolean
  stock: Num
  stockStatus: StockStatus
  taxName: string
  taxRate: Num
  fixedTax: Num
  favorite: boolean
  presentations: PosPresentation[]
  productType: ProductType
  parentId?: number
  variantLabel?: string
  variantValues?: Record<string, string>
  variantOptions?: VariantOption[]
  trackSerials: boolean
  plu?: string
  /** Droguería: se busca también por principio activo y pide la fórmula al cobrar. */
  activeIngredient?: string | null
  requiresPrescription?: boolean
  /** Licorera/tienda: se confirma la mayoría de edad antes de cobrar. Gimnasio: membresía (exige el socio). */
  adultsOnly?: boolean
  membershipDays?: number | null
}

export interface Promotion {
  id: number
  name: string
  type: 'PORCENTAJE' | 'PRECIO_POR_CANTIDAD' | 'LLEVA_PAGA' | 'COMPRA_LLEVA'
  productId?: number
  productName?: string
  categoryId?: number
  categoryName?: string
  percent?: Num
  minQty?: Num
  bundleQty?: Num
  bundlePrice?: Num
  payQty?: Num
  /** COMPRA_LLEVA: producto que sale con descuento (percent) y cuántos por cada combo; bundleQty = cuántos compra. */
  rewardProductId?: number
  rewardProductName?: string
  rewardQty?: Num
  /** Cupo: cuántas veces se puede aplicar (sin valor = sin límite), cuántas van y cuántas quedan. */
  usageLimit?: Num | null
  usedCount?: Num
  remaining?: Num | null
  startsOn?: string
  endsOn?: string
  active: boolean
}

export interface StoreSettings {
  tenantId: number
  /** Fotos en las tarjetas del POS (Tipo de negocio y módulos). Las copias viejas sin el campo = con fotos. */
  productPhotos?: boolean
  /** Sugerencias del catálogo al registrar productos (Tipo de negocio). Sin el campo = encendidas. */
  catalogSuggestions?: boolean
  pricesIncludeTax: boolean
  maxDiscountPct: Num
  allowNegativeStock: boolean
  requireOpenShift: boolean
  openAccountsLimit: number
  costMethod: 'PROMEDIO' | 'ULTIMO'
  paymentMethods: string
  receiptHeader?: string
  receiptFooter?: string
  receiptWidthMm: number
  receiptShowTax: boolean
  /** Fase 16C: diseño del recibo (JSON; null = valores por defecto). */
  receiptConfig?: string | null
  defaultTaxName: string
  defaultTaxRate: Num
  cashDenominations: string
  analysisDays: number
  noRotationDays: number
  excessDays: number
  expiryAlertDays: number
  defaultLeadDays: number
  reviewDays: number
  unusualDiffPct: Num
  unusualDiffValue: Num
  abcAPct: Num
  abcBPct: Num
  purchaseBudget: Num
  verifyDigitalPayments: boolean
  creditEnabled: boolean
  defaultCreditLimit: Num
  defaultCreditDays: number
  decliningPct: Num
  lowMarginPct: Num
  highMarginPct: Num
  rankingSize: number
  allocateExpenses: boolean
  businessType: string
  modules: string
  scalePrefixes: string
  scaleMode: 'PESO' | 'PRECIO'
  scalePluDigits: number
}

export interface SaleLineDto {
  /** Restaurante: modificadores elegidos, nota para la cocina y cuánto ya se mandó a cocina. */
  modifiers?: string | null
  kitchenNote?: string | null
  sentQty?: Num
  id: number
  productId: number
  presentationId: number
  productName: string
  presentationName: string
  factor: Num
  quantity: Num
  listPrice: Num
  unitPrice: Num
  priceAuthorizedBy?: string
  discountPct: Num
  promoName?: string
  gross: Num
  discount: Num
  taxName?: string
  taxRate: Num
  tax: Num
  lineTotal: Num
  unitCost?: Num
  returnedQty: Num
  addedBy?: string
  serials?: string[]
  components?: { productId: number; productName: string; quantity: Num }[]
}

export interface PaymentDto {
  id: number
  method: string
  amount: Num
  received?: Num
  changeGiven: Num
  reference?: string
  status: string
  userName?: string
  createdAt: string
}

/** Estado de un pago: los digitales quedan PENDIENTES hasta verificarse; el fiado es CREDITO. */
export const PAYMENT_STATUS: Record<string, { label: string; tone: 'success' | 'warning' | 'danger' | 'wallet' | 'neutral' | 'primary' }> = {
  PENDIENTE: { label: 'Por verificar', tone: 'warning' },
  CONFIRMADO: { label: 'Confirmado', tone: 'success' },
  RECHAZADO: { label: 'Rechazado', tone: 'danger' },
  REEMBOLSADO: { label: 'Reembolsado', tone: 'neutral' },
  ANULADO: { label: 'Anulado', tone: 'neutral' },
  CREDITO: { label: 'Fiado', tone: 'wallet' },
}

export interface ReturnDto {
  id: number
  number: number
  reason: string
  refundMethod: string
  refundAmount: Num
  userName?: string
  authorizedBy?: string
  createdAt: string
  lines: { saleLineId: number; productName: string; quantity: Num; amount: Num; restock: boolean; condition: string }[]
}

export interface SaleDto {
  /** Venta de práctica (modo práctica): no existe en el servidor. */
  practice?: boolean
  /** Restaurante: mesa, comensales, precuenta y propina voluntaria (aparte del total). */
  tableId?: number | null
  guests?: number | null
  prebillAt?: string | null
  tipAmount?: Num
  tipMethod?: string | null
  /** Mostrador (cafetería): número de turno del día. */
  counterNumber?: number | null
  id: number
  number?: number
  status: 'ABIERTA' | 'EN_ESPERA' | 'PAGADA' | 'ANULADA'
  accountLabel?: string
  shiftId?: number
  registerId?: number
  userId: number
  userName: string
  customerId?: number
  customerName?: string
  customerDoc?: string
  subtotal: Num
  discountTotal: Num
  taxTotal: Num
  total: Num
  costTotal?: Num
  paidTotal: Num
  changeAmount: Num
  refundedTotal: Num
  saleDiscountPct?: Num
  saleDiscountAmount?: Num
  discountAuthorizedBy?: string
  notes?: string
  clientRef?: string
  offline: boolean
  reviewFlags: string[]
  reviewedAt?: string
  createdAt: string
  completedAt?: string
  voidedAt?: string
  voidedBy?: string
  voidReason?: string
  voidAuthorizedBy?: string
  lines: SaleLineDto[]
  payments: PaymentDto[]
  returns: ReturnDto[]
  /** Documento electrónico de la venta (si la tienda factura). */
  electronicDocument?: import('./fiscalTypes').ElectronicDocumentDto | null
}

export interface SaleSummary {
  id: number
  number: number
  status: string
  userName: string
  customerName?: string
  total: Num
  refundedTotal: Num
  methods: string[]
  itemCount: number
  offline: boolean
  reviewFlags: string[]
  reviewed: boolean
  completedAt: string
}

export interface AccountSummary {
  id: number
  label: string
  userName: string
  customerName?: string
  total: Num
  itemCount: number
  createdAt: string
  version: number
}

export interface Receipt {
  sale: SaleDto
  storeName: string
  legalName?: string
  taxId?: string
  taxRegime?: string
  address?: string
  city?: string
  phone?: string
  logo?: string
  header?: string
  footer?: string
  widthMm: number
  showTax: boolean
  currency: string
  /** Dirección de la tienda en línea (si está publicada): el comprobante lleva su QR. */
  onlineSlug?: string
  /** Fase 16C: diseño del recibo (null = valores por defecto) y saldo del fiado después de la venta. */
  config?: unknown
  creditBalance?: number | null
}

export interface RegisterDto {
  id: number
  name: string
  active: boolean
  openShiftId?: number
  openShiftUser?: string
}

export interface CashMovementDto {
  id: number
  type: string
  amount: Num
  reason: string
  category?: string
  userName: string
  authorizedBy?: string
  createdAt: string
}

export interface ShiftSummary {
  id: number
  number: number
  registerId: number
  registerName: string
  userId: number
  userName: string
  status: 'OPEN' | 'CLOSED'
  openingCash: Num
  openedAt: string
  closedAt?: string
  closedByName?: string
  salesCount: number
  salesTotal: Num
  voidedCount: number
  voidedTotal: Num
  byMethod: { method: string; amount: Num; count: number }[]
  cashSales: Num
  cashIn: Num
  cashOut: Num
  expenses: Num
  adjustments: Num
  cashRefunds: Num
  refundsTotal: Num
  expectedCash: Num
  countedCash?: Num
  difference?: Num
  countDetail?: string
  closeNotes?: string
  differenceAuthorizedBy?: string
  discountTotal: Num
  movements: CashMovementDto[]
  /** Vendido a fiado en el turno (no entró dinero). */
  creditSales?: Num
  /** Abonos de fiado recibidos en el turno (cualquier medio). */
  creditPayments?: Num
}

export type InvoicePreference = 'SIEMPRE' | 'NUNCA' | 'PREGUNTAR'

export const INVOICE_PREFERENCES: Record<InvoicePreference, { label: string; hint: string }> = {
  PREGUNTAR: { label: 'Preguntar en cada venta', hint: 'El cajero marca la factura cuando el cliente la pida.' },
  SIEMPRE: { label: 'Siempre pide factura', hint: 'La caja la marca sola; cobrarle sin factura pide PIN de supervisor.' },
  NUNCA: { label: 'Nunca a su nombre', hint: 'Sus compras salen sin factura a su nombre (consumidor final o comprobante interno).' },
}

export interface Customer {
  id: number
  name: string
  docType?: string
  docNumber?: string
  phone?: string
  email?: string
  address?: string
  notes?: string
  /** Datos para facturarle a su nombre (Fase 13A). */
  dv?: string | null
  personType?: 'NATURAL' | 'JURIDICA' | null
  invoiceEmail?: string | null
  fiscalResponsibilities?: string[]
  /** Código DANE del municipio. */
  municipalityCode?: string | null
  ivaResponsible?: boolean | null
  /** Fase 16A: SIEMPRE se le factura, NUNCA a su nombre, o PREGUNTAR en cada venta. */
  invoicePreference?: InvoicePreference
  /** Qué falta para facturarle a su nombre (vacío = listo). */
  fiscalMissing?: string[]
}

export interface MovementDto {
  id: number
  productId: number
  productName: string
  type: string
  quantity: Num
  stockAfter: Num
  unitCost?: Num
  referenceType?: string
  referenceId?: number
  reason?: string
  userName?: string
  createdAt: string
}

export interface PriceHistoryDto {
  id: number
  presentationId?: number
  presentationName?: string
  field: string
  oldValue?: Num
  newValue?: Num
  reason?: string
  userName?: string
  createdAt: string
}

export const METHOD_LABELS: Record<string, string> = {
  EFECTIVO: 'Efectivo',
  TRANSFERENCIA: 'Transferencia',
  NEQUI: 'Nequi',
  DAVIPLATA: 'Daviplata',
  BREB: 'Bre-B / llave',
  TARJETA: 'Datáfono / tarjeta',
  OTRO: 'Otro',
  FIADO: 'Fiado',
  ANTICIPO: 'Anticipo (ya recibido)',
}

export const METHOD_ICONS: Record<string, string> = {
  EFECTIVO: 'payments',
  TRANSFERENCIA: 'account_balance',
  NEQUI: 'smartphone',
  DAVIPLATA: 'smartphone',
  BREB: 'key',
  TARJETA: 'credit_card',
  OTRO: 'more_horiz',
  FIADO: 'menu_book',
  ANTICIPO: 'savings',
}

export const DIGITAL_WALLETS = new Set(['NEQUI', 'DAVIPLATA', 'BREB'])

export const UNIT_LABELS: Record<string, string> = {
  UNIDAD: 'Unidad',
  KILOGRAMO: 'Kilogramo',
  GRAMO: 'Gramo',
  LITRO: 'Litro',
  MILILITRO: 'Mililitro',
  METRO: 'Metro',
  LIBRA: 'Libra',
}

/** Abreviatura para mostrar existencias: "50 kg", "12 uds". */
export const UNIT_SHORT: Record<string, string> = {
  UNIDAD: 'uds',
  KILOGRAMO: 'kg',
  GRAMO: 'g',
  LITRO: 'L',
  MILILITRO: 'ml',
  METRO: 'm',
  LIBRA: 'lb',
}
