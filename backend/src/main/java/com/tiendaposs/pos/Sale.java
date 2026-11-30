package com.tiendaposs.pos;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "sales")
public class Sale {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    public Long tenantId;
    public Long number;
    /** ABIERTA (cuenta abierta), EN_ESPERA (venta guardada), PAGADA, ANULADA. */
    public String status;
    public String accountLabel;
    /** Mesa (restaurante). Varias cuentas pueden compartir mesa cuando se divide la cuenta. */
    public Long tableId;
    /** Profesional que atendió (servicios): las comisiones se calculan con él. */
    public Long staffId;
    public Integer guests;
    /** Se imprimió la precuenta: la mesa queda "por cobrar". */
    public Instant prebillAt;
    /** Propina voluntaria, aparte del total (es del personal, no ingreso de la tienda). */
    public BigDecimal tipAmount = BigDecimal.ZERO;
    public String tipMethod;
    /** Restaurante: el mesero cobró en la mesa y entregó a la caja (la caja confirma el cobro con estos datos). */
    public Instant handoffAt;
    public String handoffBy;
    public String handoffMethod;
    public BigDecimal handoffReceived;
    /** Total de la cuenta cuando se entregó (si después se agregan platos, la caja ve la diferencia). */
    public BigDecimal handoffTotal;
    public BigDecimal handoffTip;
    public String handoffTipMethod;
    public String handoffReference;
    public String handoffNote;
    public Long shiftId;
    public Long registerId;
    public Long userId;
    public String userName;
    public Long customerId;
    public String customerName;
    public String customerDoc;
    public BigDecimal subtotal = BigDecimal.ZERO;
    public BigDecimal discountTotal = BigDecimal.ZERO;
    public BigDecimal taxTotal = BigDecimal.ZERO;
    public BigDecimal total = BigDecimal.ZERO;
    public BigDecimal costTotal = BigDecimal.ZERO;
    public BigDecimal paidTotal = BigDecimal.ZERO;
    public BigDecimal changeAmount = BigDecimal.ZERO;
    public BigDecimal refundedTotal = BigDecimal.ZERO;
    public BigDecimal saleDiscountPct;
    public BigDecimal saleDiscountAmount;
    public String discountAuthorizedBy;
    public String notes;
    public String clientRef;
    public boolean offline;
    /** El cliente pidió factura electrónica a su nombre. */
    public boolean invoiceRequested;
    /** Factura de remisiones: la mercancía ya salió del inventario al entregarse, la venta no la vuelve a descontar. */
    public boolean remissionBilled;
    /** Cupo de promociones que gasta esta venta al cobrarse (lo llena el cálculo; no se guarda en la fila). */
    @Transient
    public java.util.Map<Long, BigDecimal> promoUses = java.util.Map.of();
    @Transient
    public java.util.Map<Long, String> promoNames = java.util.Map.of();
    /** Quién autorizó cobrar sin factura a un cliente que siempre la pide (Fase 16A). */
    public String invoiceSkippedBy;
    public String reviewFlags;
    public Instant reviewedAt;
    public Instant createdAt = Instant.now();
    public Instant completedAt;
    public Instant voidedAt;
    public String voidedBy;
    public String voidReason;
    public String voidAuthorizedBy;
    @Version
    public int version;
}
