package com.ppms.ancillary;

import com.ppms.common.dto.PageRequests;
import com.ppms.common.dto.PagedResponse;
import com.ppms.common.idempotency.IdempotencyService;
import com.ppms.common.idempotency.IdempotentRequest;
import com.ppms.user.CostVisibility;
import com.ppms.user.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * REST controller for the Ancillary Products feature.
 *
 * All endpoints are scoped to /{pumpId}/ancillary/... to keep them consistent
 * with ExpenseController and other pump-scoped controllers.
 *
 * Role rules:
 * - Product management (create/update/status/price): OWNER, ADMIN only
 * - Stock deliveries: OWNER, ADMIN (a stock-in needs its purchase cost)
 * - Sales: OWNER, ADMIN, MANAGER
 * - Read endpoints: any authenticated user (guards applied per endpoint); purchase cost only for OWNER, ADMIN
 */
@Slf4j
@RestController
@RequestMapping("/api/pumps")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('OWNER', 'ADMIN', 'MANAGER', 'OPERATOR')")
public class AncillaryProductController {

    private final AncillaryProductRepository productRepository;
    private final AncillaryProductPriceRepository priceRepository;
    private final AncillaryStockDeliveryRepository deliveryRepository;
    private final AncillaryProductAccessService accessService;
    private final AncillaryProductQueryService queryService;
    private final AncillaryInventoryWorkflowService workflowService;
    private final IdempotencyService idempotencyService;

    // ── Product catalog ───────────────────────────────────────────────────────

    /**
     * GET /api/pumps/{pumpId}/ancillary/products
     * Returns all products for this pump, all statuses.
     * Each product includes the current selling price (null if not set).
     */
    @GetMapping("/{pumpId}/ancillary/products")
    public ResponseEntity<List<AncillaryProductResponse>> getProducts(
            @PathVariable Long pumpId,
            @AuthenticationPrincipal User currentUser) {
        return ResponseEntity.ok(CostVisibility.hideCostInListUnlessAllowed(currentUser,
                queryService.getProducts(pumpId), AncillaryProductResponse::withoutCost));
    }

    /**
     * POST /api/pumps/{pumpId}/ancillary/products
     * Creates a new SKU in the catalog for this pump.
     * Initial stock is 0 — stock-in is recorded separately via the deliveries endpoint.
     * When sellingPricePerUnit is sent, the first price row is created in the same transaction.
     * Owner/Admin only.
     */
    @PostMapping("/{pumpId}/ancillary/products")
    @PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
    public ResponseEntity<AncillaryProductResponse> createProduct(
            @PathVariable Long pumpId,
            @Valid @RequestBody CreateProductRequest request,
            @AuthenticationPrincipal User currentUser) {

        AncillaryProduct product = workflowService.createProduct(pumpId, request, currentUser);

        log.info("Ancillary product created: pump={}, productId={}, name={}, by={}",
                pumpId, product.getId(), product.getName(), currentUser.getId());

        return ResponseEntity.status(HttpStatus.CREATED).body(queryService.toProductResponseWithLots(product));
    }

    /**
     * PATCH /api/pumps/{pumpId}/ancillary/products/{id}
     * Updates brand, variant, lowStockThreshold, GST rate and/or HSN code.
     * Name, packageSize, and unitOfMeasure cannot be changed after creation.
     * Owner/Admin only.
     */
    @PatchMapping("/{pumpId}/ancillary/products/{id}")
    @PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
    public ResponseEntity<AncillaryProductResponse> updateProduct(
            @PathVariable Long pumpId,
            @PathVariable Long id,
            @Valid @RequestBody UpdateProductRequest request,
            @AuthenticationPrincipal User currentUser) {

        AncillaryProduct product = workflowService.updateProduct(pumpId, id, request);

        log.info("Ancillary product updated: pump={}, productId={}, by={}", pumpId, id, currentUser.getId());

        return ResponseEntity.ok(queryService.toProductResponseWithLots(product));
    }

    /**
     * PATCH /api/pumps/{pumpId}/ancillary/products/{id}/status
     * Toggles product status between ACTIVE and INACTIVE.
     * Inactive products cannot be sold or restocked.
     * Owner/Admin only.
     */
    @PatchMapping("/{pumpId}/ancillary/products/{id}/status")
    @PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
    public ResponseEntity<AncillaryProductResponse> setProductStatus(
            @PathVariable Long pumpId,
            @PathVariable Long id,
            @RequestParam AncillaryProductStatus status,
            @AuthenticationPrincipal User currentUser) {

        AncillaryProduct product = workflowService.setProductStatus(pumpId, id, status);

        log.info("Ancillary product status changed: pump={}, productId={}, newStatus={}, by={}",
                pumpId, id, status, currentUser.getId());

        return ResponseEntity.ok(queryService.toProductResponseWithLots(product));
    }

    // ── Selling price history ─────────────────────────────────────────────────

    /**
     * GET /api/pumps/{pumpId}/ancillary/products/{id}/prices
     * Returns full price history for a product, newest first.
     */
    @GetMapping("/{pumpId}/ancillary/products/{id}/prices")
    public ResponseEntity<List<AncillaryProductPrice>> getPriceHistory(
            @PathVariable Long pumpId,
            @PathVariable Long id) {
        accessService.requireProductForPump(id, pumpId);
        return ResponseEntity.ok(priceRepository.findByProductIdOrderByEffectiveFromDesc(id));
    }

    /**
     * POST /api/pumps/{pumpId}/ancillary/products/{id}/prices
     * Sets a new selling price. Does not modify previous price rows — immutable history.
     * Owner/Admin only.
     */
    @PostMapping("/{pumpId}/ancillary/products/{id}/prices")
    @PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
    public ResponseEntity<AncillaryProductPrice> setPrice(
            @PathVariable Long pumpId,
            @PathVariable Long id,
            @Valid @RequestBody SetProductPriceRequest request,
            @AuthenticationPrincipal User currentUser) {

        AncillaryProductPrice price = workflowService.setPrice(pumpId, id, request, currentUser);

        log.info("Ancillary product price set: pump={}, productId={}, price={}, by={}",
                pumpId, id, price.getPricePerUnit(), currentUser.getId());

        return ResponseEntity.status(HttpStatus.CREATED).body(price);
    }

    // ── Stock deliveries ──────────────────────────────────────────────────────

    /**
     * POST /api/pumps/{pumpId}/ancillary/products/{id}/deliveries
     * Records a stock-in batch. Creates an inventory lot for FIFO tracking.
     * Owner/Admin only, since every stock-in carries its purchase cost.
     */
    @PostMapping("/{pumpId}/ancillary/products/{id}/deliveries")
    @PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
    public ResponseEntity<AncillaryStockDelivery> recordDelivery(
            @PathVariable Long pumpId,
            @PathVariable Long id,
            @Valid @RequestBody RecordStockDeliveryRequest request,
            @AuthenticationPrincipal User currentUser) {

        AncillaryInventoryWorkflowService.DeliveryResult result = workflowService.recordDelivery(
                pumpId, id, request, currentUser);
        AncillaryStockDelivery delivery = result.getDelivery();
        AncillaryStockLot lot = result.getLot();

        log.info("Ancillary delivery recorded: pump={}, productId={}, units={}, cost={}, lot={}, backfilled={}, by={}",
                pumpId, id, request.getQuantityUnits(), delivery.getCostPricePerUnit(),
                lot.getId(), delivery.isBackfilled(), currentUser.getId());

        return ResponseEntity.status(HttpStatus.CREATED).body(delivery);
    }

    /**
     * GET /api/pumps/{pumpId}/ancillary/deliveries?page=0&size=50
     * Returns paginated deliveries for a pump, newest first.
     */
    @GetMapping("/{pumpId}/ancillary/deliveries")
    public ResponseEntity<PagedResponse<AncillaryStockDelivery>> getDeliveries(
            @PathVariable Long pumpId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @AuthenticationPrincipal User currentUser) {
        return ResponseEntity.ok(CostVisibility.hideCostInPageUnlessAllowed(currentUser, PagedResponse.of(
                deliveryRepository.findByPumpIdOrderByDeliveryDateDescCreatedAtDesc(pumpId, PageRequests.of(page, size))),
                AncillaryStockDelivery::withoutCost));
    }

    // ── Counter sales ─────────────────────────────────────────────────────────

    /**
     * POST /api/pumps/{pumpId}/ancillary/sales
     * Records a counter sale. Performs FIFO lot deduction and snapshots the current price.
     *
     * Business rules enforced:
     * 1. Product must be ACTIVE and belong to this pump.
     * 2. A selling price must be set — sale is rejected if no price exists. Only OWNER/ADMIN may sell at a
     *    price other than the configured one (audit-logged).
     * 3. Stock must be sufficient — rejected if not enough units available.
     * 4. CREDIT sales require clientName.
     * 5. Only OWNER, ADMIN, MANAGER can record sales.
     * An Idempotency-Key header makes a resend after a timeout return the first sale instead of recording two.
     */
    @PostMapping("/{pumpId}/ancillary/sales")
    @PreAuthorize("hasAnyRole('OWNER', 'ADMIN', 'MANAGER')")
    public ResponseEntity<?> recordSale(
            @PathVariable Long pumpId,
            @Valid @RequestBody RecordAncillarySaleRequest request,
            @RequestHeader(value = IdempotencyService.HEADER, required = false) String idempotencyKey,
            HttpServletRequest httpRequest,
            @AuthenticationPrincipal User currentUser) {
        return idempotencyService.runOnce(IdempotentRequest.of(currentUser.getId(), idempotencyKey, httpRequest, request),
                () -> recordSaleOnce(pumpId, request, currentUser));
    }

    private ResponseEntity<AncillarySaleResponse> recordSaleOnce(Long pumpId, RecordAncillarySaleRequest request,
                                                                 User currentUser) {
        AncillaryInventoryWorkflowService.SaleResult result = workflowService.recordSale(pumpId, request, currentUser);
        AncillaryProduct product = result.getProduct();
        AncillarySale sale = result.getSale();

        log.info("Ancillary sale recorded: pump={}, productId={}, saleId={}, units={}, total={}, mode={}, by={}",
                pumpId, product.getId(), sale.getId(), request.getQuantityUnits(),
                sale.getTotalAmount(), request.getPaymentMode(), currentUser.getId());

        if (result.getCashEvent() != null) {
            log.info("Cash event recorded for ancillary sale: pump={}, saleId={}, amount={}",
                    pumpId, sale.getId(), sale.getTotalWithGst());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(queryService.toSaleResponse(sale, product));
    }

    /**
     * POST /api/pumps/{pumpId}/ancillary/sales/backfill
     * Retroactively records a historical counter sale for a past date.
     *
     * Business rules enforced:
     * 1. Only OWNER and ADMIN are allowed (managers cannot backfill).
     * 2. saleDate must be strictly before today (IST).
     * 3. The selling price is resolved from the product's price history unless one is given (audit-logged when different).
     * 4. At least one active lot must have been delivered on or before saleDate.
     * 5. Total available units across those historical lots must cover the requested quantity.
     * An Idempotency-Key header makes a resend after a timeout return the first sale instead of recording two.
     */
    @PostMapping("/{pumpId}/ancillary/sales/backfill")
    @PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
    public ResponseEntity<?> backfillSale(
            @PathVariable Long pumpId,
            @Valid @RequestBody BackfillSaleRequest request,
            @RequestHeader(value = IdempotencyService.HEADER, required = false) String idempotencyKey,
            HttpServletRequest httpRequest,
            @AuthenticationPrincipal User currentUser) {
        return idempotencyService.runOnce(IdempotentRequest.of(currentUser.getId(), idempotencyKey, httpRequest, request),
                () -> {
                    AncillaryInventoryWorkflowService.SaleResult result =
                            workflowService.backfillSale(pumpId, request, currentUser);
                    return ResponseEntity.status(HttpStatus.CREATED)
                            .body(queryService.toSaleResponse(result.getSale(), result.getProduct()));
                });
    }

    /**
     * GET /api/pumps/{pumpId}/ancillary/sales?page=0&size=50
     * Returns paginated sales for a pump, newest first.
     */
    @GetMapping("/{pumpId}/ancillary/sales")
    public ResponseEntity<PagedResponse<AncillarySaleResponse>> getSales(
            @PathVariable Long pumpId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {

        return ResponseEntity.ok(queryService.getSales(pumpId, page, size));
    }

    // ── Stock lots ────────────────────────────────────────────────────────────

    /**
     * GET /api/pumps/{pumpId}/ancillary/products/{id}/lots
     * Returns all ACTIVE FIFO lots for the product in consumption order (oldest first).
     * Exhausted lots are excluded — the dialog only shows remaining stock.
     * Any authenticated user can view this; the cost price only reaches OWNER and ADMIN.
     */
    @GetMapping("/{pumpId}/ancillary/products/{id}/lots")
    public ResponseEntity<List<AncillaryLotDetailResponse>> getActiveLots(
            @PathVariable Long pumpId,
            @PathVariable Long id,
            @AuthenticationPrincipal User currentUser) {

        accessService.requireProductForPump(id, pumpId);
        return ResponseEntity.ok(CostVisibility.hideCostInListUnlessAllowed(currentUser,
                queryService.getActiveLots(id), AncillaryLotDetailResponse::withoutCost));
    }

    /**
     * PATCH /api/pumps/{pumpId}/ancillary/lots/{lotId}
     * Adjusts a lot's cost price and/or remaining quantity (stock correction).
     * Owner/Admin only.
     *
     * When remainingQuantity changes, product.currentStockUnits is adjusted by the delta
     * so the product's total stock stays consistent.
     */
    @PatchMapping("/{pumpId}/ancillary/lots/{lotId}")
    @PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
    public ResponseEntity<AncillaryLotDetailResponse> updateLot(
            @PathVariable Long pumpId,
            @PathVariable Long lotId,
            @Valid @RequestBody UpdateLotRequest request,
            @AuthenticationPrincipal User currentUser) {

        AncillaryInventoryWorkflowService.LotCorrectionResult result = workflowService.updateLot(pumpId, lotId, request, currentUser);
        AncillaryStockLot lot = result.getLot();

        log.info("Ancillary lot corrected: pump={}, lotId={}, remainingQty={}, costPrice={}, by={}",
                pumpId, lotId, lot.getRemainingQuantity(), lot.getCostPricePerUnit(), currentUser.getId());
        return ResponseEntity.ok(queryService.toLotDetailResponse(lot, result.getDelivery()));
    }
}
