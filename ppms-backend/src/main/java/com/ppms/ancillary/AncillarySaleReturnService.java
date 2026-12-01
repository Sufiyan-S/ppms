package com.ppms.ancillary;

import com.ppms.common.exception.EntityType;
import com.ppms.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;

/**
 * Puts units a client returned against a credit note back into the lots their sale took them from, newest lot first,
 * at the lots' own cost. The sale's consumption rows stay as they are, so the sale day's cost of goods keeps matching
 * its revenue, which a credit note does not change either.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AncillarySaleReturnService {

    private final AncillarySaleRepository saleRepository;
    private final AncillaryProductAccessService accessService;
    private final AncillaryProductRepository productRepository;
    private final AncillaryLotConsumptionRepository consumptionRepository;
    private final AncillaryStockLotRepository lotRepository;

    /**
     * @param alreadyReturned units earlier credit notes on the sale already put back, which are skipped
     * @return the units put back into stock
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int restockReturnedUnits(Long pumpId, Long saleId, int alreadyReturned, int units) {
        AncillarySale sale = saleRepository.findById(saleId)
                .filter(found -> found.getPumpId().equals(pumpId))
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.SALE, "Sale not found"));
        AncillaryProduct product = accessService.requireProductForPumpForUpdate(sale.getProductId(), pumpId);
        List<AncillaryLotConsumption> newestFirst = consumptionRepository.findBySaleId(saleId).stream()
                .sorted(Comparator.comparing(AncillaryLotConsumption::getId).reversed())
                .toList();

        int toSkip = alreadyReturned;
        int left = units;
        for (AncillaryLotConsumption consumption : newestFirst) {
            if (left == 0) {
                break;
            }
            int skipped = Math.min(toSkip, consumption.getQuantityConsumed());
            toSkip -= skipped;
            int back = Math.min(left, consumption.getQuantityConsumed() - skipped);
            if (back > 0) {
                AncillaryStockLot lot = accessService.requireLotForPump(consumption.getLotId(), pumpId);
                int room = lot.getOriginalQuantity() - lot.getRemainingQuantity();
                int restored = Math.min(back, room);
                lot.setRemainingQuantity(lot.getRemainingQuantity() + restored);
                lot.setStatus(AncillaryLotStatus.ACTIVE);
                lotRepository.save(lot);
                left -= restored;
                if (restored < back) {
                    log.warn("Returned units do not fit lot {}: sale={}, wanted={}, room={}", lot.getId(), saleId, back, room);
                }
            }
        }
        int restocked = units - left;
        product.setCurrentStockUnits(product.getCurrentStockUnits() + restocked);
        productRepository.save(product);
        if (left > 0) {
            log.warn("Returned units not restocked: pump={}, sale={}, returned={}, restocked={}", pumpId, saleId, units,
                    restocked);
        }
        log.info("Returned units restocked: pump={}, sale={}, product={}, units={}", pumpId, saleId, product.getId(),
                restocked);
        return restocked;
    }
}
