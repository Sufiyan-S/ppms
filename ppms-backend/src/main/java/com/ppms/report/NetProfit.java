package com.ppms.report;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The one net profit rule of the DAY balance sheet, the profit and loss report and the month close: fuel and counter
 * product gross profit plus the dip and drain result, less expenses, payroll, bank charges, chargebacks and bad debt.
 * The parts are summed as they are and rounded once, so two reports over the same days give the same net.
 */
public record NetProfit(BigDecimal fuelGrossProfit, BigDecimal productGrossProfit, BigDecimal dipNetAmount,
                        BigDecimal expenses, BigDecimal payroll, BigDecimal bankCharges, BigDecimal chargebacks,
                        BigDecimal badDebtWrittenOff) {

    public BigDecimal amount() {
        return fuelGrossProfit.add(productGrossProfit).add(dipNetAmount)
                .subtract(expenses).subtract(payroll).subtract(bankCharges).subtract(chargebacks).subtract(badDebtWrittenOff)
                .setScale(2, RoundingMode.HALF_UP);
    }
}
