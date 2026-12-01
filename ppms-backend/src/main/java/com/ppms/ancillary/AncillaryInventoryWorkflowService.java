package com.ppms.ancillary;

import com.ppms.fleet.PendingVehicleUsage;
import com.ppms.fleet.VehicleCreditCheck;
import com.ppms.fleet.VehicleCreditDecision;
import com.ppms.fleet.VehicleCreditInput;
import com.ppms.common.exception.EntityType;
import com.ppms.common.exception.ErrorCodes;
import com.ppms.common.time.BusinessClock;
import com.ppms.audit.AuditAction;
import com.ppms.audit.AuditService;
import com.ppms.cash.CashEvent;
import com.ppms.cash.CashEventRepository;
import com.ppms.cash.CashEventType;
import com.ppms.common.exception.BusinessException;
import com.ppms.common.exception.ResourceNotFoundException;
import com.ppms.credit.CreditAccountPolicyService;
import com.ppms.credit.CreditClient;
import com.ppms.credit.CreditClientRepository;
import com.ppms.credit.CreditInterestService;
import com.ppms.dayclose.ClosedDayGuard;
import com.ppms.invoice.GstFields;
import com.ppms.pump.PumpLocation;
import com.ppms.pump.PumpLocationRepository;
import com.ppms.report.BalanceSheetStalenessService;
import com.ppms.report.StaleReasons;
import com.ppms.transaction.TransactionPaymentMode;
import com.ppms.user.User;
import com.ppms.user.UserRole;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AncillaryInventoryWorkflowService {

    private final AncillaryProductRepository productRepository;
    private final AncillaryProductPriceRepository priceRepository;
    private final AncillaryStockDeliveryRepository deliveryRepository;
    private final AncillaryStockLotRepository lotRepository;
    private final AncillaryLotConsumptionRepository consumptionRepository;
    private final AncillarySaleRepository saleRepository;
    private final CashEventRepository cashEventRepository;
    private final AncillaryProductAccessService accessService;
    private final CreditClientRepository creditClientRepository;
    private final CreditAccountPolicyService creditAccountPolicyService;
    private final AuditService auditService;
    private final BusinessClock businessClock;
    private final BalanceSheetStalenessService balanceSheetStalenessService;
    private final PumpLocationRepository pumpLocationRepository;
    private final ClosedDayGuard closedDayGuard;
    private final VehicleCreditCheck vehicleCreditCheck;
    private final CreditInterestService creditInterestService;

    @Transactional
    public AncillaryProduct createProduct(Long pumpId, CreateProductRequest request, User currentUser) {
        BigDecimal gstRate = request.getGstRatePercent() != null
                ? request.getGstRatePercent().setScale(2, RoundingMode.HALF_UP)
                : new BigDecimal("18.00");

        AncillaryProduct product = AncillaryProduct.builder()
                .pumpId(pumpId)
                .name(request.getName().trim())
                .brand(request.getBrand() != null ? request.getBrand().trim() : null)
                .variant(request.getVariant() != null ? request.getVariant().trim() : null)
                .packageSize(request.getPackageSize().setScale(3, RoundingMode.HALF_UP))
                .unitOfMeasure(request.getUnitOfMeasure())
                .currentStockUnits(0)
                .lowStockThreshold(request.getLowStockThreshold())
                .gstRatePercent(gstRate)
                .hsnCode(GstFields.normaliseHsnCode(request.getHsnCode()))
                .status(AncillaryProductStatus.ACTIVE)
                .build();

        AncillaryProduct savedProduct = productRepository.save(product);
        if (request.getSellingPricePerUnit() != null) {
            priceRepository.save(newPrice(savedProduct, request.getSellingPricePerUnit(), currentUser));
        }
        return savedProduct;
    }

    @Transactional
    public AncillaryProduct updateProduct(Long pumpId, Long productId, UpdateProductRequest request) {
        AncillaryProduct product = accessService.requireProductForPumpForUpdate(productId, pumpId);
        if (request.getBrand() != null) {
            product.setBrand(request.getBrand().isBlank() ? null : request.getBrand().trim());
        }
        if (request.getVariant() != null) {
            product.setVariant(request.getVariant().isBlank() ? null : request.getVariant().trim());
        }
        if (request.isLowStockThresholdProvided()) {
            product.setLowStockThreshold(request.getLowStockThreshold());
        }
        if (request.getGstRatePercent() != null) {
            product.setGstRatePercent(request.getGstRatePercent().setScale(2, RoundingMode.HALF_UP));
        }
        if (request.getHsnCode() != null) {
            product.setHsnCode(GstFields.normaliseHsnCode(request.getHsnCode()));
        }
        return productRepository.save(product);
    }

    @Transactional
    public AncillaryProduct setProductStatus(Long pumpId, Long productId, AncillaryProductStatus status) {
        AncillaryProduct product = accessService.requireProductForPumpForUpdate(productId, pumpId);
        product.setStatus(status);
        return productRepository.save(product);
    }

    /**
     * A price takes effect now, or from the start of an earlier day given as effectiveFrom, so a sale of that day can
     * be backfilled at the price it was sold at. Sales already recorded keep the price they were sold at.
     */
    @Transactional
    public AncillaryProductPrice setPrice(Long pumpId, Long productId, SetProductPriceRequest request, User currentUser) {
        AncillaryProduct product = accessService.requireProductForPump(productId, pumpId);
        LocalDate today = businessClock.today();
        LocalDate effectiveDay = request.getEffectiveFrom();
        if (effectiveDay != null && effectiveDay.isAfter(today)) {
            throw new BusinessException(ErrorCodes.PRODUCT_PRICE_EFFECTIVE_DATE_IN_FUTURE,
                    Map.of("effectiveFrom", effectiveDay.toString()),
                    "A price can take effect from today or an earlier day, not from " + effectiveDay + ".");
        }
        boolean backdated = effectiveDay != null && effectiveDay.isBefore(today);
        OffsetDateTime effectiveFrom = backdated ? businessClock.startOfDay(effectiveDay) : businessClock.now();
        AncillaryProductPrice price = priceRepository.save(newPrice(product, request.getPricePerUnit(), effectiveFrom,
                currentUser));
        if (backdated) {
            auditService.log(pumpId, AuditAction.ANCILLARY_PRICE_OVERRIDDEN, "AncillaryProduct", product.getId().toString(),
                    "Selling price of '" + product.getName() + "' set to ₹" + price.getPricePerUnit()
                            + " effective from " + effectiveDay, currentUser);
        }
        return price;
    }

    private AncillaryProductPrice newPrice(AncillaryProduct product, BigDecimal pricePerUnit, User currentUser) {
        return newPrice(product, pricePerUnit, businessClock.now(), currentUser);
    }

    private AncillaryProductPrice newPrice(AncillaryProduct product, BigDecimal pricePerUnit, OffsetDateTime effectiveFrom,
                                           User currentUser) {
        return AncillaryProductPrice.builder()
                .productId(product.getId())
                .pumpId(product.getPumpId())
                .pricePerUnit(pricePerUnit.setScale(2, RoundingMode.HALF_UP))
                .effectiveFrom(effectiveFrom)
                .setByUserId(currentUser.getId())
                .build();
    }

    @Transactional
    public DeliveryResult recordDelivery(Long pumpId, Long productId, RecordStockDeliveryRequest request, User currentUser) {
        AncillaryProduct product = accessService.requireProductForPumpForUpdate(productId, pumpId);
        if (product.getStatus() == AncillaryProductStatus.INACTIVE) {
            throw new BusinessException(ErrorCodes.PRODUCT_INACTIVE_FOR_DELIVERY,
                    Map.of("productName", product.getName()),
                    "Product '" + product.getName() + "' is INACTIVE. Re-activate it before recording a delivery.");
        }

        closedDayGuard.requireOpen(pumpId, request.getDeliveryDate());
        // Mark as backfilled when the delivery date is before today — historical entry.
        boolean isBackfilled = request.getDeliveryDate().isBefore(businessClock.today());
        String invoiceReference = GstFields.trimmedOrNull(request.getInvoiceReference());
        PurchaseGst purchaseGst = request.getGst() == null ? null : PurchaseGst.of(request.getGst(),
                pumpLocationRepository.findById(pumpId).map(PumpLocation::getGstin).orElse(null), invoiceReference,
                businessClock.today());

        AncillaryStockDelivery newDelivery = AncillaryStockDelivery.builder()
                .productId(product.getId())
                .pumpId(pumpId)
                .quantityUnits(request.getQuantityUnits())
                .costPricePerUnit(request.getCostPricePerUnit().setScale(2, RoundingMode.HALF_UP))
                .deliveryDate(request.getDeliveryDate())
                .invoiceReference(invoiceReference)
                .notes(request.getNotes())
                .loggedByUserId(currentUser.getId())
                .isBackfilled(isBackfilled)
                .build();
        if (purchaseGst != null) {
            purchaseGst.applyTo(newDelivery);
        }
        AncillaryStockDelivery delivery = deliveryRepository.save(newDelivery);

        AncillaryStockLot lot = lotRepository.save(AncillaryStockLot.builder()
                .deliveryId(delivery.getId())
                .productId(product.getId())
                .pumpId(pumpId)
                .originalQuantity(request.getQuantityUnits())
                .remainingQuantity(request.getQuantityUnits())
                .costPricePerUnit(delivery.getCostPricePerUnit())
                .deliveryDate(request.getDeliveryDate())
                .status(AncillaryLotStatus.ACTIVE)
                .build());

        product.setCurrentStockUnits(product.getCurrentStockUnits() + request.getQuantityUnits());
        productRepository.save(product);

        auditService.log(pumpId,
                delivery.isBackfilled() ? AuditAction.ANCILLARY_DELIVERY_BACKFILLED : AuditAction.ANCILLARY_DELIVERY_RECORDED,
                "AncillaryStockDelivery", delivery.getId().toString(),
                (delivery.isBackfilled() ? "Backfilled stock delivery: " : "Stock delivery: ")
                + product.getName() + " × " + request.getQuantityUnits() +
                " units at ₹" + delivery.getCostPricePerUnit() + "/unit"
                + (purchaseGst != null ? ", GST input ₹" + purchaseGst.totalGst() + " from " + purchaseGst.supplierGstin() : ""),
                currentUser);

        return DeliveryResult.builder()
                .product(product)
                .delivery(delivery)
                .lot(lot)
                .build();
    }

    @Transactional
    public SaleResult recordSale(Long pumpId, RecordAncillarySaleRequest request, User currentUser) {
        AncillaryProduct product = accessService.requireProductForPumpForUpdate(request.getProductId(), pumpId);
        requireSellable(product);
        if (request.getClientId() != null && !creditClientRepository.existsByIdAndPumpId(request.getClientId(), pumpId)) {
            throw new ResourceNotFoundException(EntityType.CREDIT_CLIENT, "Credit client not found");
        }
        CreditClient creditClient = requireCreditClientForCreditSale(pumpId, request.getPaymentMode(), request.getClientId());
        if (product.getCurrentStockUnits() < request.getQuantityUnits()) {
            throw new BusinessException(ErrorCodes.PRODUCT_INSUFFICIENT_STOCK,
                    Map.of("productName", product.getName(),
                           "availableUnits", String.valueOf(product.getCurrentStockUnits()),
                           "requestedUnits", String.valueOf(request.getQuantityUnits())),
                    "Insufficient stock for '" + product.getName() + "'. Available: "
                            + product.getCurrentStockUnits() + " units, requested: " + request.getQuantityUnits() + " units.");
        }

        BigDecimal sellingPrice = resolveSellingPrice(pumpId, product, request.getSellingPricePerUnit(), currentUser);
        LocalDate today = businessClock.today();
        closedDayGuard.requireOpen(pumpId, today);
        validateCreditSale(pumpId, creditClient, sellingPrice, request.getQuantityUnits());
        VehicleCreditDecision vehicle = checkVehicle(creditClient, new VehicleCreditInput(request.getVehicleId(),
                request.getVehicleRegistration(), request.getDriverName(), request.getDriverPhone()),
                sellingPrice, request.getQuantityUnits(), today);

        AncillarySale sale = saleRepository.save(withVehicle(newSale(pumpId, product, request.getQuantityUnits(),
                sellingPrice, request.getPaymentMode(), clientNameOf(creditClient, request.getClientName()),
                request.getBillNo(), request.getNotes(), currentUser), vehicle)
                .clientId(request.getClientId())
                .saleDate(today)
                .build());

        deductFromLots(product.getId(), sale.getId(), request.getQuantityUnits());
        CashEvent cashEvent = reduceStockAndRecordCash(product, sale, "Counter sale: ", today, currentUser);
        markSaleDayStale(product, sale);

        auditService.log(pumpId, AuditAction.ANCILLARY_SALE_RECORDED,
                "AncillarySale", sale.getId().toString(),
                "Sale: " + product.getName() + " × " + request.getQuantityUnits() + " units, total ₹" +
                sale.getTotalAmount() + " (" + request.getPaymentMode() + ")",
                currentUser);

        return SaleResult.builder()
                .product(product)
                .sale(sale)
                .cashEvent(cashEvent)
                .build();
    }

    /**
     * The sale uses the product's configured current price. Only OWNER/ADMIN may sell at a different
     * price, and such overrides are audit-logged.
     */
    private BigDecimal resolveSellingPrice(Long pumpId, AncillaryProduct product, BigDecimal requestedPrice, User currentUser) {
        BigDecimal configuredPrice = priceRepository
                .findFirstByProductIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(product.getId(), businessClock.now())
                .map(price -> price.getPricePerUnit().setScale(2, RoundingMode.HALF_UP))
                .orElseThrow(() -> new BusinessException(ErrorCodes.PRODUCT_SELLING_PRICE_NOT_SET,
                        Map.of("productName", product.getName()),
                        "No selling price is set for '" + product.getName() + "'. Set a price before recording a sale."));
        return priceAllowedFor(pumpId, product, configuredPrice, requestedPrice, currentUser);
    }

    /** No requested price, or the configured one, sells at the configured price; any other price needs an Owner or Admin. */
    private BigDecimal priceAllowedFor(Long pumpId, AncillaryProduct product, BigDecimal configuredPrice,
                                       BigDecimal requestedPrice, User currentUser) {
        if (requestedPrice == null) {
            return configuredPrice;
        }
        BigDecimal requested = requestedPrice.setScale(2, RoundingMode.HALF_UP);
        if (requested.compareTo(configuredPrice) == 0) {
            return configuredPrice;
        }
        boolean canOverride = currentUser.getRole() == UserRole.OWNER
                || currentUser.getRole() == UserRole.ADMIN
                || currentUser.getRole() == UserRole.SUPER_ADMIN;
        if (!canOverride) {
            throw new BusinessException(ErrorCodes.PRODUCT_PRICE_OVERRIDE_NOT_ALLOWED,
                    Map.of("productName", product.getName(), "sellingPrice", configuredPrice.toPlainString()),
                    "The selling price for '" + product.getName() + "' is ₹" + configuredPrice
                    + ". Only an Owner or Admin can sell at a different price.");
        }
        auditService.log(pumpId, AuditAction.ANCILLARY_PRICE_OVERRIDDEN,
                "AncillaryProduct", product.getId().toString(),
                "Sold '" + product.getName() + "' at ₹" + requested + " instead of configured ₹" + configuredPrice,
                currentUser);
        return requested;
    }

    @Transactional
    public LotCorrectionResult updateLot(Long pumpId, Long lotId, UpdateLotRequest request, User currentUser) {
        AncillaryProduct product = accessService.requireProductForPumpForUpdate(
                accessService.requireProductIdOfLot(lotId, pumpId), pumpId);
        AncillaryStockLot lot = accessService.requireLotForPump(lotId, pumpId);
        closedDayGuard.requireOpen(pumpId, businessClock.today());
        int oldRemaining = lot.getRemainingQuantity();

        if (request.getRemainingQuantity() != null) {
            int newQty = request.getRemainingQuantity();
            if (newQty < 0) {
                throw new BusinessException(ErrorCodes.LOT_REMAINING_QUANTITY_NEGATIVE, Map.of(),
                        "Remaining quantity cannot be negative.");
            }
            if (newQty > lot.getOriginalQuantity()) {
                throw new BusinessException(ErrorCodes.LOT_REMAINING_ABOVE_ORIGINAL,
                        Map.of("originalQuantity", String.valueOf(lot.getOriginalQuantity())),
                        "Remaining quantity cannot exceed original quantity (" + lot.getOriginalQuantity() + ").");
            }
            int delta = newQty - lot.getRemainingQuantity();
            lot.setRemainingQuantity(newQty);
            lot.setStatus(newQty == 0 ? AncillaryLotStatus.EXHAUSTED : AncillaryLotStatus.ACTIVE);
            product.setCurrentStockUnits(product.getCurrentStockUnits() + delta);
            productRepository.save(product);
        }

        if (request.getCostPricePerUnit() != null) {
            if (request.getCostPricePerUnit().compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessException(ErrorCodes.LOT_COST_PRICE_NOT_POSITIVE, Map.of(),
                        "Cost price must be greater than 0.");
            }
            BigDecimal oldCost = lot.getCostPricePerUnit();
            BigDecimal newCost = request.getCostPricePerUnit().setScale(2, RoundingMode.HALF_UP);
            lot.setCostPricePerUnit(newCost);
            if (newCost.compareTo(oldCost) != 0) {
                recostSoldUnits(pumpId, product, lot, oldCost, newCost, currentUser);
            }
        }

        AncillaryStockLot savedLot = lotRepository.save(lot);
        if (savedLot.getRemainingQuantity() != oldRemaining) {
            auditService.log(pumpId, AuditAction.ANCILLARY_LOT_CORRECTED, "AncillaryStockLot", savedLot.getId().toString(),
                    "Stock of '" + product.getName() + "' lot corrected from " + oldRemaining + " to "
                            + savedLot.getRemainingQuantity() + " unit(s) left", currentUser);
            log.info("Ancillary lot stock corrected: pump={}, lot={}, remaining {} -> {}, by={}", pumpId, savedLot.getId(),
                    oldRemaining, savedLot.getRemainingQuantity(), currentUser.getId());
        }
        AncillaryStockDelivery delivery = deliveryRepository.findById(savedLot.getDeliveryId()).orElse(null);
        return LotCorrectionResult.builder()
                .lot(savedLot)
                .delivery(delivery)
                .build();
    }

    /** Units already sold from the lot take the corrected cost, so product profit on those days is right. */
    private void recostSoldUnits(Long pumpId, AncillaryProduct product, AncillaryStockLot lot,
                                 BigDecimal oldCost, BigDecimal newCost, User currentUser) {
        List<AncillaryLotConsumption> consumptions = consumptionRepository.findByLotId(lot.getId());
        consumptions.forEach(consumption -> consumption.setCostPricePerUnit(newCost));
        consumptionRepository.saveAll(consumptions);

        int unitsRecosted = consumptions.stream().mapToInt(AncillaryLotConsumption::getQuantityConsumed).sum();
        Set<LocalDate> saleDates = saleRepository.findAllById(
                        consumptions.stream().map(AncillaryLotConsumption::getSaleId).collect(Collectors.toSet()))
                .stream().map(AncillarySale::getSaleDate).collect(Collectors.toSet());
        closedDayGuard.requireOpen(pumpId, saleDates);
        balanceSheetStalenessService.markDaySheetsStale(pumpId, saleDates,
                StaleReasons.productCostCorrected(product.getName(), oldCost.toString(), newCost.toString()));

        log.info("Ancillary lot re-costed: pump={}, lot={}, cost {} -> {}, unitsRecosted={}, days={}",
                pumpId, lot.getId(), oldCost, newCost, unitsRecosted, saleDates.size());
        auditService.log(pumpId, AuditAction.LOT_COST_CORRECTED, "AncillaryStockLot", lot.getId().toString(),
                "Cost of '" + product.getName() + "' lot corrected ₹" + oldCost + " → ₹" + newCost + " per unit; " +
                unitsRecosted + " unit(s) already sold re-costed",
                currentUser);
    }

    /**
     * Retroactively records a historical counter sale.
     *
     * Business rules enforced:
     * 0. The product must be ACTIVE, as for a live sale.
     * 1. saleDate must be strictly before today (IST).
     * 2. A selling price must have been in effect on saleDate — resolved from price history; only an Owner or Admin
     *    may record it at a different price, which is audit-logged as for a live sale.
     * 3. At least one active stock lot must have a deliveryDate ≤ saleDate.
     * 4. The total remaining quantity across those historical lots must cover the request.
     * 5. Only ADMIN and OWNER roles are allowed (enforced at the controller layer).
     *
     * The FIFO deduction is restricted to lots whose deliveryDate ≤ saleDate so that
     * stock that arrived AFTER the sale date is never consumed retroactively.
     */
    @Transactional
    public SaleResult backfillSale(Long pumpId, BackfillSaleRequest request, User currentUser) {
        if (!request.getSaleDate().isBefore(businessClock.today())) {
            throw new BusinessException(ErrorCodes.BACKFILL_SALE_DATE_NOT_IN_PAST,
                    Map.of(),
                    "Sale date must be strictly in the past. Use the regular Sell button for today's sales.");
        }
        closedDayGuard.requireOpen(pumpId, request.getSaleDate());

        if (request.getClientId() != null && !creditClientRepository.existsByIdAndPumpId(request.getClientId(), pumpId)) {
            throw new ResourceNotFoundException(EntityType.CREDIT_CLIENT, "Credit client not found");
        }
        CreditClient creditClient = requireCreditClientForCreditSale(pumpId, request.getPaymentMode(), request.getClientId());

        AncillaryProduct product = accessService.requireProductForPumpForUpdate(request.getProductId(), pumpId);
        requireSellable(product);

        BigDecimal sellingPrice = priceAllowedFor(pumpId, product, priceOnDate(product, request.getSaleDate()),
                request.getSellingPricePerUnit(), currentUser);
        List<AncillaryStockLot> historicalLots = lotsCoveringBackfill(product, request);
        validateCreditSale(pumpId, creditClient, sellingPrice, request.getQuantityUnits());
        VehicleCreditDecision vehicle = checkVehicle(creditClient, new VehicleCreditInput(request.getVehicleId(),
                request.getVehicleRegistration(), request.getDriverName(), request.getDriverPhone()),
                sellingPrice, request.getQuantityUnits(), request.getSaleDate());

        AncillarySale sale = saleRepository.save(withVehicle(newSale(pumpId, product, request.getQuantityUnits(),
                sellingPrice, request.getPaymentMode(), clientNameOf(creditClient, request.getClientName()),
                request.getBillNo(), request.getNotes(), currentUser), vehicle)
                .clientId(request.getClientId())
                .saleDate(request.getSaleDate())
                .isBackfilled(true)
                .build());

        deductFromSpecificLots(historicalLots, sale.getId(), request.getQuantityUnits());
        // Dated to the sale day so that day's cash reconciliation includes it.
        CashEvent cashEvent = reduceStockAndRecordCash(product, sale, "Backfilled sale: ", request.getSaleDate(), currentUser);
        markSaleDayStale(product, sale);
        if (creditClient != null) {
            creditInterestService.recalculateChargedInterestFrom(creditClient.getId(), request.getSaleDate(),
                    "Recalculated after a counter sale dated " + request.getSaleDate(), currentUser);
        }

        log.info("Ancillary sale backfilled: pump={}, productId={}, saleId={}, saleDate={}, units={}, price={}, by={}",
                pumpId, product.getId(), sale.getId(), request.getSaleDate(),
                request.getQuantityUnits(), sellingPrice, currentUser.getId());

        auditService.log(pumpId, AuditAction.ANCILLARY_SALE_BACKFILLED,
                "AncillarySale", sale.getId().toString(),
                "Backfilled sale: " + product.getName() + " × " + request.getQuantityUnits() +
                " units on " + request.getSaleDate() + ", total ₹" +
                sale.getTotalAmount() + " (" + request.getPaymentMode() + ")",
                currentUser);

        return SaleResult.builder()
                .product(product)
                .sale(sale)
                .cashEvent(cashEvent)
                .build();
    }

    private static void requireSellable(AncillaryProduct product) {
        if (product.getStatus() == AncillaryProductStatus.INACTIVE) {
            throw new BusinessException(ErrorCodes.PRODUCT_INACTIVE_FOR_SALE, Map.of("productName", product.getName()),
                    "Product '" + product.getName() + "' is INACTIVE and cannot be sold.");
        }
    }

    /** The DAY sheet of the sale date shows the day's product sales and their cost. */
    private void markSaleDayStale(AncillaryProduct product, AncillarySale sale) {
        balanceSheetStalenessService.markDaySheetsStale(sale.getPumpId(), List.of(sale.getSaleDate()),
                StaleReasons.counterSaleRecorded(product.getName(), sale.getQuantityUnits()));
    }

    // A price set at any time on the sale date applies to that day's sales.
    private BigDecimal priceOnDate(AncillaryProduct product, LocalDate saleDate) {
        OffsetDateTime endOfSaleDay = saleDate.plusDays(1).atStartOfDay(businessClock.zone()).toOffsetDateTime();
        return priceRepository
                .findFirstByProductIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(product.getId(), endOfSaleDay)
                .map(AncillaryProductPrice::getPricePerUnit)
                .orElseThrow(() -> new BusinessException(ErrorCodes.PRODUCT_HISTORICAL_PRICE_NOT_SET,
                        Map.of("productName", product.getName(), "saleDate", String.valueOf(saleDate)),
                        "No selling price of '" + product.getName() + "' was in effect on " + saleDate
                        + ". Set its price with an 'effective from' date on or before " + saleDate
                        + ", then backfill this sale."));
    }

    private List<AncillaryStockLot> lotsCoveringBackfill(AncillaryProduct product, BackfillSaleRequest request) {
        List<AncillaryStockLot> historicalLots = lotRepository
                .findActiveLotsByProductAvailableOnDate(product.getId(), request.getSaleDate());
        int availableOnDate = historicalLots.stream()
                .mapToInt(AncillaryStockLot::getRemainingQuantity)
                .sum();
        if (availableOnDate < request.getQuantityUnits()) {
            throw new BusinessException(ErrorCodes.PRODUCT_INSUFFICIENT_HISTORICAL_STOCK,
                    Map.of("productName", product.getName(),
                           "saleDate", String.valueOf(request.getSaleDate()),
                           "availableUnits", availableOnDate,
                           "requestedUnits", String.valueOf(request.getQuantityUnits())),
                    "Insufficient historical stock for '" + product.getName() +
                    "' on " + request.getSaleDate() +
                    ". Stock available from lots delivered on or before that date: " + availableOnDate +
                    " units. Requested: " + request.getQuantityUnits() +
                    " units. Record a historical stock delivery first.");
        }
        return historicalLots;
    }

    /** A credit sale must name a client of this pump, so the amount lands on an account that is billed and charged. */
    private CreditClient requireCreditClientForCreditSale(Long pumpId, TransactionPaymentMode paymentMode, Long clientId) {
        if (paymentMode != TransactionPaymentMode.CREDIT) {
            return null;
        }
        if (clientId == null) {
            throw new BusinessException(ErrorCodes.PRODUCT_CREDIT_SALE_NEEDS_CLIENT, Map.of(),
                    "Choose a credit client for a CREDIT sale.");
        }
        return creditClientRepository.findById(clientId)
                .filter(client -> client.getPumpId().equals(pumpId))
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.CREDIT_CLIENT, "Credit client not found"));
    }

    /** Same limit, extension and overdue rules as a fuel credit sale; locks the group's limit holder until commit. */
    private void validateCreditSale(Long pumpId, CreditClient creditClient, BigDecimal sellingPrice, int quantityUnits) {
        if (creditClient == null) {
            return;
        }
        creditAccountPolicyService.validateCreditSaleAllowed(pumpId, creditClient, saleTotal(sellingPrice, quantityUnits));
    }

    /** Counter sales have no fuel, so only the approved list and the monthly rupee limit apply. Null for a non-credit sale. */
    private VehicleCreditDecision checkVehicle(CreditClient creditClient, VehicleCreditInput input,
                                               BigDecimal sellingPrice, int quantityUnits, LocalDate saleDate) {
        if (creditClient == null) {
            return null;
        }
        return vehicleCreditCheck.check(creditClient, input, null, saleTotal(sellingPrice, quantityUnits), null,
                saleDate, new PendingVehicleUsage());
    }

    private static AncillarySale.AncillarySaleBuilder withVehicle(AncillarySale.AncillarySaleBuilder sale,
                                                                  VehicleCreditDecision vehicle) {
        if (vehicle == null) {
            return sale;
        }
        return sale.vehicleId(vehicle.vehicleId())
                .vehicleRegistration(vehicle.registration())
                .driverName(vehicle.driverName())
                .driverPhone(vehicle.driverPhone())
                .vehicleFlag(vehicle.flag());
    }

    private static String clientNameOf(CreditClient creditClient, String requestedName) {
        if (creditClient != null && (requestedName == null || requestedName.isBlank())) {
            return creditClient.getName();
        }
        return requestedName;
    }

    private static BigDecimal saleTotal(BigDecimal sellingPrice, int quantityUnits) {
        return sellingPrice.multiply(new BigDecimal(quantityUnits)).setScale(2, RoundingMode.HALF_UP);
    }

    private AncillarySale.AncillarySaleBuilder newSale(Long pumpId, AncillaryProduct product, int quantityUnits,
                                                       BigDecimal sellingPrice, TransactionPaymentMode paymentMode,
                                                       String clientName, String billNo, String notes, User soldBy) {
        BigDecimal totalAmount = saleTotal(sellingPrice, quantityUnits);
        return AncillarySale.builder()
                .pumpId(pumpId)
                .productId(product.getId())
                .quantityUnits(quantityUnits)
                .sellingPricePerUnit(sellingPrice)
                .totalAmount(totalAmount)
                .gstAmount(BigDecimal.ZERO.setScale(2))
                .totalWithGst(totalAmount)
                .gstRatePercent(product.getGstRatePercent().setScale(2, RoundingMode.HALF_UP))
                .paymentMode(paymentMode)
                .clientName(clientName != null ? clientName.trim() : null)
                .billNo(billNo != null ? billNo.trim() : null)
                .notes(notes)
                .soldByUserId(soldBy.getId());
    }

    private CashEvent reduceStockAndRecordCash(AncillaryProduct product, AncillarySale sale, String descriptionPrefix,
                                               LocalDate cashDate, User recordedBy) {
        product.setCurrentStockUnits(product.getCurrentStockUnits() - sale.getQuantityUnits());
        productRepository.save(product);

        if (sale.getPaymentMode() != TransactionPaymentMode.CASH) {
            return null;
        }
        return cashEventRepository.save(CashEvent.builder()
                .pumpId(sale.getPumpId())
                .eventType(CashEventType.CASH_IN)
                .amount(sale.getTotalAmount())
                .description(descriptionPrefix + product.getName() + " × " + sale.getQuantityUnits()
                        + " units (Sale #" + sale.getId() + ")")
                .eventDate(cashDate)
                .recordedByUserId(recordedBy.getId())
                .build());
    }

    private void deductFromLots(Long productId, Long saleId, int unitsToDeduct) {
        int uncovered = consumeOldestFirst(lotRepository.findActiveLotsByProductFifo(productId), saleId, unitsToDeduct);
        if (uncovered > 0) {
            log.error("Ancillary stock lot shortage: productId={}, saleId={}, {} units not covered by any lot",
                    productId, saleId, uncovered);
            throw new BusinessException(ErrorCodes.PRODUCT_LOTS_DO_NOT_COVER_SALE, Map.of("uncoveredUnits", uncovered),
                    "Stock lots for this product do not cover " + uncovered
                    + " of the requested units. Correct the stock lots before selling.");
        }
    }

    /**
     * Backfill variant: the caller passes the historically available lots, already locked.
     * A shortfall is only logged because backfilled sales are reconciled manually.
     */
    private void deductFromSpecificLots(List<AncillaryStockLot> lots, Long saleId, int unitsToDeduct) {
        int uncovered = consumeOldestFirst(lots, saleId, unitsToDeduct);
        if (uncovered > 0) {
            log.warn("Backfill sale lot shortage: saleId={}, {} units not covered by historical lots. Investigate lot state.",
                    saleId, uncovered);
        }
    }

    /** Consumes units from the given lots in order and returns how many units no lot could cover. */
    private int consumeOldestFirst(List<AncillaryStockLot> lots, Long saleId, int unitsToDeduct) {
        int remaining = unitsToDeduct;
        for (AncillaryStockLot lot : lots) {
            if (remaining <= 0) break;

            int consume = Math.min(remaining, lot.getRemainingQuantity());
            lot.setRemainingQuantity(lot.getRemainingQuantity() - consume);
            if (lot.getRemainingQuantity() == 0) {
                lot.setStatus(AncillaryLotStatus.EXHAUSTED);
            }
            lotRepository.save(lot);

            consumptionRepository.save(AncillaryLotConsumption.builder()
                    .lotId(lot.getId())
                    .saleId(saleId)
                    .quantityConsumed(consume)
                    .costPricePerUnit(lot.getCostPricePerUnit())
                    .build());

            remaining -= consume;
        }
        return remaining;
    }

    @Getter
    @Builder
    public static class DeliveryResult {
        private AncillaryProduct product;
        private AncillaryStockDelivery delivery;
        private AncillaryStockLot lot;
    }

    @Getter
    @Builder
    public static class SaleResult {
        private AncillaryProduct product;
        private AncillarySale sale;
        private CashEvent cashEvent;
    }

    @Getter
    @Builder
    public static class LotCorrectionResult {
        private AncillaryStockLot lot;
        private AncillaryStockDelivery delivery;
    }
}
