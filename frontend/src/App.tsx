import { lazy, Suspense, type ReactNode } from 'react'
import { Navigate, Route, Routes } from 'react-router-dom'
import AppShell, { MAIN_NAV } from './components/AppShell'
import { GuideProvider } from './components/guide'
import { Spinner } from './components/ui'
import { useAuth } from './lib/auth'
import MorePage from './pages/MorePage'
import CashPage from './pages/cash/CashPage'
import PosPage from './pages/pos/PosPage'
import LoginPage from './pages/auth/LoginPage'
import LegalGate from './components/LegalGate'

// Pantallas que se cargan cuando se abren (el service worker igual las guarda todas para usar sin internet).
const SuppliersPage = lazy(() => import('./pages/purchasing/SuppliersPage'))
const SupplierDetailPage = lazy(() => import('./pages/purchasing/SupplierDetailPage'))
const PurchasesPage = lazy(() => import('./pages/purchasing/PurchasesPage'))
const OrderDetailPage = lazy(() => import('./pages/purchasing/OrderDetailPage'))
const SmartInventoryPage = lazy(() => import('./pages/inventory/SmartInventoryPage'))
const CountDetailPage = lazy(() => import('./pages/inventory/CountsPages').then((m) => ({ default: m.CountDetailPage })))
const CountsPage = lazy(() => import('./pages/inventory/CountsPages').then((m) => ({ default: m.CountsPage })))
const PetsPage = lazy(() => import('./pages/verticals/PetsPage'))
const OpticalPage = lazy(() => import('./pages/verticals/OpticalPage'))
const SchoolListsPage = lazy(() => import('./pages/verticals/SchoolListsPage'))
const GymPage = lazy(() => import('./pages/verticals/GymPage'))
const CounterPage = lazy(() => import('./pages/counter/CounterPage'))
const PrescriptionsPage = lazy(() => import('./pages/pharmacy/PrescriptionsPage'))
const ExpiringPage = lazy(() => import('./pages/inventory/CountsPages').then((m) => ({ default: m.ExpiringPage })))
const AssistantPage = lazy(() => import('./pages/assistant/AssistantPage'))
const RecommendationsPage = lazy(() => import('./pages/assistant/RecommendationsPage'))
const NotificationsPage = lazy(() => import('./pages/notifications/NotificationsPage'))
const BackupsPage = lazy(() => import('./pages/admin/BackupsPage'))
const SubscriptionPage = lazy(() => import('./pages/admin/SubscriptionPage'))
const DashboardPage = lazy(() => import('./pages/dashboard/DashboardPage'))
const AnalyticsPage = lazy(() => import('./pages/analytics/AnalyticsPage'))
const ProfitabilityPage = lazy(() => import('./pages/analytics/ProfitabilityPage'))
const PaymentsPage = lazy(() => import('./pages/payments/PaymentsPage'))
const FinancePage = lazy(() => import('./pages/finance/FinancePage'))
const CreditDetailPage = lazy(() => import('./pages/credit/CreditPages').then((m) => ({ default: m.CreditDetailPage })))
const CreditListPage = lazy(() => import('./pages/credit/CreditPages').then((m) => ({ default: m.CreditListPage })))
const SalesPage = lazy(() => import('./pages/sales/SalesPage'))
const PosSettingsPage = lazy(() => import('./pages/admin/PosSettingsPage'))
const InventoryPage = lazy(() => import('./pages/inventory/InventoryPage'))
const MovementsPage = lazy(() => import('./pages/inventory/MovementsPage'))
const PromotionsPage = lazy(() => import('./pages/inventory/PromotionsPage'))
const ActivityPage = lazy(() => import('./pages/admin/ActivityPage'))
const ProfilePage = lazy(() => import('./pages/admin/ProfilePage'))
const RolesPage = lazy(() => import('./pages/admin/RolesPage'))
const StoreSettingsPage = lazy(() => import('./pages/admin/StoreSettingsPage'))
const UsersPage = lazy(() => import('./pages/admin/UsersPage'))
const ForgotPasswordPage = lazy(() => import('./pages/auth/RecoverPages').then((m) => ({ default: m.ForgotPasswordPage })))
const ResetPasswordPage = lazy(() => import('./pages/auth/RecoverPages').then((m) => ({ default: m.ResetPasswordPage })))
const RegisterPage = lazy(() => import('./pages/auth/RegisterPage'))
const SsoPage = lazy(() => import('./pages/auth/SsoPage'))
const FiscalPage = lazy(() => import('./pages/fiscal/FiscalPage'))
const AccountingPage = lazy(() => import('./pages/accounting/AccountingPage'))
const PayrollPage = lazy(() => import('./pages/payroll/PayrollPage'))
const BusinessPage = lazy(() => import('./pages/admin/BusinessPage'))
const StorefrontPage = lazy(() => import('./pages/public/StorefrontPage'))
const OrderTrackPage = lazy(() => import('./pages/public/OrderTrackPage'))
const OnlineStorePage = lazy(() => import('./pages/online/OnlineStorePage'))
const OrdersPage = lazy(() => import('./pages/online/OrdersPage'))
const WarrantyPage = lazy(() => import('./pages/inventory/WarrantyPage'))
const ScaleLabelsPage = lazy(() => import('./pages/inventory/ScaleLabelsPage'))
const CodeSheetPage = lazy(() => import('./pages/inventory/CodeSheetPage'))
const GuidePage = lazy(() => import('./pages/guide/GuidePage'))
const OutboxPage = lazy(() => import('./pages/offline/OutboxPage'))
const LegalPublicPage = lazy(() => import('./pages/legal/LegalPublicPage'))
const LegalCenterPage = lazy(() => import('./pages/legal/LegalCenterPage'))
const QuotesPage = lazy(() => import('./pages/quotes/QuotesPage'))
const FloorPage = lazy(() => import('./pages/restaurant/FloorPage'))
const KitchenPage = lazy(() => import('./pages/restaurant/KitchenPage'))
const RestaurantSettingsPage = lazy(() => import('./pages/restaurant/RestaurantSettingsPage'))
const ReservationsPage = lazy(() => import('./pages/restaurant/ReservationsPage'))
const AgendaPage = lazy(() => import('./pages/services/AgendaPage'))
const ServiceOrdersPage = lazy(() => import('./pages/services/ServiceOrdersPage'))
const ServiceOrderDetailPage = lazy(() => import('./pages/services/ServiceOrderDetailPage'))
const CommissionsPage = lazy(() => import('./pages/services/CommissionsPage'))
const ServicesSettingsPage = lazy(() => import('./pages/services/ServicesSettingsPage'))
const BookingPage = lazy(() => import('./pages/public/BookingPage'))
const PresalePage = lazy(() => import('./pages/distribution/PresalePage'))
const DispatchPage = lazy(() => import('./pages/distribution/DispatchPages'))
const DispatchDetailPage = lazy(() => import('./pages/distribution/DispatchPages').then((m) => ({ default: m.DispatchDetailPage })))
const DistributionSettingsPage = lazy(() => import('./pages/distribution/DistributionSettingsPage'))
const DistributionReportPage = lazy(() => import('./pages/distribution/DistributionSettingsPage').then((m) => ({ default: m.DistributionReportPage })))
const QuoteEditorPage = lazy(() => import('./pages/quotes/QuoteEditorPage'))
const QuoteDetailPage = lazy(() => import('./pages/quotes/QuoteDetailPage'))
const ReceiveGoodsPage = lazy(() => import('./pages/purchasing/ReceiveGoodsPage'))
const RemissionsPage = lazy(() => import('./pages/remissions/RemissionsPage'))
const RemissionEditorPage = lazy(() => import('./pages/remissions/RemissionEditorPage'))
const RemissionDetailPage = lazy(() => import('./pages/remissions/RemissionDetailPage'))
const QuotePublicPage = lazy(() => import('./pages/public/QuotePublicPage'))

function RequireAuth({ children }: { children: ReactNode }) {
  const { me, loading } = useAuth()
  if (loading) return <Spinner />
  if (!me) return <Navigate to="/login" replace />
  // Sin aceptar los documentos legales vigentes no se entra a la app.
  if (me.legalPending?.length) return <LegalGate pending={me.legalPending} />
  return <>{children}</>
}

function PublicOnly({ children }: { children: ReactNode }) {
  const { me, loading } = useAuth()
  if (loading) return <Spinner />
  if (me) return <Navigate to="/" replace />
  return <>{children}</>
}

function Guard({ when, children }: { when: (can: (p: string) => boolean) => boolean; children: ReactNode }) {
  const { can } = useAuth()
  return when(can) ? <>{children}</> : <Navigate to="/" replace />
}

/** El asistente con IA solo existe si está encendido en la plataforma y el usuario tiene el permiso. */
function AssistantRoute() {
  const { me, can } = useAuth()
  return me?.assistantEnabled && can('ASISTENTE_IA') ? <AssistantPage /> : <Navigate to="/" replace />
}

/** Primera pestaña que el usuario puede ver según sus permisos. */
function Home() {
  const { can } = useAuth()
  const first = MAIN_NAV.find((n) => n.show(can))
  return <Navigate to={first?.to ?? '/mas'} replace />
}

export default function App() {
  return (
    <Suspense fallback={<Spinner />}>
    <Routes>
      {/* Vitrina pública de cada tienda: abre con o sin sesión. */}
      <Route path="/t/:slug" element={<StorefrontPage />} />
      <Route path="/t/:slug/pedido/:token" element={<OrderTrackPage />} />
      <Route path="/t/:slug/citas" element={<BookingPage />} />
      {/* Cotización o prefactura que la tienda le comparte al cliente. */}
      <Route path="/c/:token" element={<QuotePublicPage />} />
      <Route path="/legal" element={<Navigate to="/legal/terminos" replace />} />
      <Route path="/legal/:slug" element={<LegalPublicPage />} />
      {/* Llegada desde el login de ecomerxio.com (código de un solo uso). */}
      <Route path="/sso" element={<SsoPage />} />
      <Route path="/login" element={<PublicOnly><LoginPage /></PublicOnly>} />
      <Route path="/registro" element={<PublicOnly><RegisterPage /></PublicOnly>} />
      <Route path="/recuperar" element={<PublicOnly><ForgotPasswordPage /></PublicOnly>} />
      <Route path="/restablecer" element={<ResetPasswordPage />} />
      <Route element={<RequireAuth><GuideProvider><AppShell /></GuideProvider></RequireAuth>}>
        <Route index element={<Home />} />
        <Route path="/pos" element={<Guard when={(c) => c('POS_VENDER') || c('MESAS_ATENDER')}><PosPage /></Guard>} />
        <Route path="/dashboard" element={<Guard when={(c) => c('DASHBOARD_VER')}><DashboardPage /></Guard>} />
        <Route path="/analitica" element={<Guard when={(c) => c('REPORTES_VER')}><AnalyticsPage /></Guard>} />
        <Route path="/rentabilidad" element={<Guard when={(c) => c('COSTOS_VER')}><ProfitabilityPage /></Guard>} />
        <Route path="/caja" element={<Guard when={(c) => c('CAJA_OPERAR') || c('CAJA_SUPERVISAR')}><CashPage /></Guard>} />
        <Route path="/ventas" element={<SalesPage />} />
        <Route path="/ajustes-pos" element={<PosSettingsPage />} />
        <Route path="/inventario" element={<Guard when={(c) => c('INVENTARIO_VER') || c('PRODUCTOS_VER')}><InventoryPage /></Guard>} />
        <Route path="/inventario/inteligente" element={<Guard when={(c) => c('INVENTARIO_VER')}><SmartInventoryPage /></Guard>} />
        <Route path="/inventario/conteos" element={<Guard when={(c) => c('INVENTARIO_CONTEO') || c('INVENTARIO_VER')}><CountsPage /></Guard>} />
        <Route path="/inventario/conteos/:id" element={<Guard when={(c) => c('INVENTARIO_CONTEO') || c('INVENTARIO_VER')}><CountDetailPage /></Guard>} />
        <Route path="/inventario/vencimientos" element={<Guard when={(c) => c('INVENTARIO_VER')}><ExpiringPage /></Guard>} />
        <Route path="/proveedores" element={<Guard when={(c) => c('PROVEEDORES_VER') || c('COMPRAS_VER')}><SuppliersPage /></Guard>} />
        <Route path="/proveedores/:id" element={<Guard when={(c) => c('PROVEEDORES_VER') || c('COMPRAS_VER')}><SupplierDetailPage /></Guard>} />
        <Route path="/compras" element={<Guard when={(c) => c('COMPRAS_VER') || c('COMPRAS_RECIBIR')}><PurchasesPage /></Guard>} />
        <Route path="/ingreso-mercancia" element={<Guard when={(c) => c('COMPRAS_RECIBIR')}><ReceiveGoodsPage /></Guard>} />
        <Route path="/compras/:id" element={<Guard when={(c) => c('COMPRAS_VER') || c('COMPRAS_RECIBIR')}><OrderDetailPage /></Guard>} />
        <Route path="/promociones" element={<Guard when={(c) => c('PRODUCTOS_PRECIOS')}><PromotionsPage /></Guard>} />
        <Route path="/movimientos" element={<Guard when={(c) => c('INVENTARIO_VER')}><MovementsPage /></Guard>} />
        <Route path="/pagos" element={<Guard when={(c) => c('PAGOS_VERIFICAR') || c('PAGOS_CONCILIAR') || c('REPORTES_VER')}><PaymentsPage /></Guard>} />
        <Route path="/fiados" element={<Guard when={(c) => c('FIADO_GESTIONAR') || c('FIADO_AUTORIZAR') || c('FINANZAS_VER')}><CreditListPage /></Guard>} />
        <Route path="/fiados/:id" element={<Guard when={(c) => c('FIADO_GESTIONAR') || c('FIADO_AUTORIZAR') || c('FINANZAS_VER')}><CreditDetailPage /></Guard>} />
        <Route path="/finanzas" element={<Guard when={(c) => c('FINANZAS_VER') || c('FINANZAS_GASTOS')}><FinancePage /></Guard>} />
        <Route path="/finanzas/por-pagar" element={<Guard when={(c) => c('FINANZAS_VER') || c('FINANZAS_GASTOS') || c('COMPRAS_VER')}><FinancePage /></Guard>} />
        <Route path="/notificaciones" element={<NotificationsPage />} />
        <Route path="/respaldos" element={<Guard when={(c) => c('CONFIG_EDITAR')}><BackupsPage /></Guard>} />
        <Route path="/asistente" element={<AssistantRoute />} />
        <Route path="/recomendaciones" element={<Guard when={(c) => c('COSTOS_VER') || c('PRODUCTOS_PRECIOS')}><RecommendationsPage /></Guard>} />
        <Route path="/facturacion" element={<Guard when={(c) => c('FACTURACION_CONFIGURAR')}><FiscalPage /></Guard>} />
        <Route path="/contabilidad" element={<Guard when={(c) => c('CONTABILIDAD_VER')}><AccountingPage /></Guard>} />
        <Route path="/nomina" element={<Guard when={(c) => c('NOMINA_VER') || c('NOMINA_GESTIONAR')}><PayrollPage /></Guard>} />
        <Route path="/mas" element={<MorePage />} />
        <Route path="/suscripcion" element={<SubscriptionPage />} />
        <Route path="/legal-y-privacidad" element={<LegalCenterPage />} />
        <Route path="/mesas" element={<Guard when={(c) => c('POS_VENDER') || c('MESAS_ATENDER')}><FloorPage /></Guard>} />
        <Route path="/reservas" element={<Guard when={(c) => c('POS_VENDER') || c('MESAS_ATENDER')}><ReservationsPage /></Guard>} />
        <Route path="/mesas/configurar" element={<Guard when={(c) => c('CONFIG_EDITAR') || c('PRODUCTOS_EDITAR')}><RestaurantSettingsPage /></Guard>} />
        <Route path="/cocina" element={<Guard when={(c) => c('POS_VENDER') || c('COCINA_VER')}><KitchenPage /></Guard>} />
        <Route path="/preventa" element={<Guard when={(c) => c('POS_VENDER')}><PresalePage /></Guard>} />
        <Route path="/despachos" element={<Guard when={(c) => c('POS_VENDER')}><DispatchPage /></Guard>} />
        <Route path="/despachos/:id" element={<Guard when={(c) => c('POS_VENDER')}><DispatchDetailPage /></Guard>} />
        <Route path="/distribucion/configurar" element={<Guard when={(c) => c('CONFIG_EDITAR') || c('PRODUCTOS_PRECIOS')}><DistributionSettingsPage /></Guard>} />
        <Route path="/distribucion/reportes" element={<Guard when={(c) => c('REPORTES_VER')}><DistributionReportPage /></Guard>} />
        <Route path="/agenda" element={<Guard when={(c) => c('POS_VENDER')}><AgendaPage /></Guard>} />
        <Route path="/ordenes-servicio" element={<Guard when={(c) => c('POS_VENDER')}><ServiceOrdersPage /></Guard>} />
        <Route path="/ordenes-servicio/:id" element={<Guard when={(c) => c('POS_VENDER')}><ServiceOrderDetailPage /></Guard>} />
        <Route path="/comisiones" element={<Guard when={(c) => c('FINANZAS_VER')}><CommissionsPage /></Guard>} />
        <Route path="/servicios/configurar" element={<Guard when={(c) => c('CONFIG_EDITAR') || c('PRODUCTOS_EDITAR')}><ServicesSettingsPage /></Guard>} />
        <Route path="/cotizaciones" element={<Guard when={(c) => c('COTIZACIONES_VER')}><QuotesPage /></Guard>} />
        <Route path="/cotizaciones/nueva" element={<Guard when={(c) => c('COTIZACIONES_CREAR')}><QuoteEditorPage /></Guard>} />
        <Route path="/cotizaciones/:id" element={<Guard when={(c) => c('COTIZACIONES_VER')}><QuoteDetailPage /></Guard>} />
        <Route path="/cotizaciones/:id/editar" element={<Guard when={(c) => c('COTIZACIONES_CREAR')}><QuoteEditorPage /></Guard>} />
        <Route path="/remisiones" element={<Guard when={(c) => c('REMISIONES_VER')}><RemissionsPage /></Guard>} />
        <Route path="/remisiones/nueva" element={<Guard when={(c) => c('REMISIONES_CREAR')}><RemissionEditorPage /></Guard>} />
        <Route path="/remisiones/:id" element={<Guard when={(c) => c('REMISIONES_VER')}><RemissionDetailPage /></Guard>} />
        <Route path="/remisiones/:id/editar" element={<Guard when={(c) => c('REMISIONES_CREAR')}><RemissionEditorPage /></Guard>} />
        <Route path="/negocio" element={<BusinessPage />} />
        <Route path="/tienda-online" element={<OnlineStorePage />} />
        <Route path="/mascotas" element={<Guard when={(c) => c('POS_VENDER')}><PetsPage /></Guard>} />
        <Route path="/formulas-opticas" element={<Guard when={(c) => c('POS_VENDER')}><OpticalPage /></Guard>} />
        <Route path="/listas-utiles" element={<Guard when={(c) => c('POS_VENDER')}><SchoolListsPage /></Guard>} />
        <Route path="/entrada" element={<Guard when={(c) => c('POS_VENDER')}><GymPage /></Guard>} />
        <Route path="/pedidos" element={<Guard when={(c) => c('POS_VENDER')}><OrdersPage /></Guard>} />
        <Route path="/mostrador" element={<Guard when={(c) => c('POS_VENDER')}><CounterPage /></Guard>} />
        <Route path="/formulas" element={<Guard when={(c) => c('REPORTES_VER')}><PrescriptionsPage /></Guard>} />
        <Route path="/garantias" element={<Guard when={(c) => c('POS_VENDER') || c('POS_DEVOLUCION') || c('INVENTARIO_VER') || c('PRODUCTOS_VER')}><WarrantyPage /></Guard>} />
        <Route path="/hoja-codigos" element={<Guard when={(c) => c('PRODUCTOS_VER') || c('INVENTARIO_VER')}><CodeSheetPage /></Guard>} />
        <Route path="/etiquetas-bascula" element={<Guard when={(c) => c('PRODUCTOS_VER') || c('INVENTARIO_VER')}><ScaleLabelsPage /></Guard>} />
        <Route path="/guia" element={<GuidePage />} />
        <Route path="/pendientes" element={<OutboxPage />} />
        <Route path="/usuarios" element={<Guard when={(c) => c('USUARIOS_GESTIONAR')}><UsersPage /></Guard>} />
        <Route path="/roles" element={<Guard when={(c) => c('ROLES_GESTIONAR') || c('USUARIOS_GESTIONAR')}><RolesPage /></Guard>} />
        <Route path="/actividad" element={<Guard when={(c) => c('AUDITORIA_VER')}><ActivityPage /></Guard>} />
        <Route path="/configuracion" element={<StoreSettingsPage />} />
        <Route path="/perfil" element={<ProfilePage />} />
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
    </Suspense>
  )
}
