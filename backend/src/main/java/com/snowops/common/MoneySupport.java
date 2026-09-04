package com.snowops.common;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class MoneySupport {
    private MoneySupport() {
    }

    public static long rublesToKopecks(long rubles) {
        if (rubles < 0) {
            throw DomainException.badRequest("MONEY_AMOUNT_NEGATIVE", "Денежная сумма не может быть отрицательной.");
        }
        try {
            return Math.multiplyExact(rubles, 100L);
        } catch (ArithmeticException exception) {
            throw DomainException.badRequest("MONEY_AMOUNT_TOO_LARGE", "Денежная сумма превышает допустимый предел.");
        }
    }

    public static long materialTotalKopecks(BigDecimal quantity, long unitPriceKopecks, long maxTotalKopecks) {
        try {
            long value = quantity.multiply(BigDecimal.valueOf(unitPriceKopecks))
                .setScale(0, RoundingMode.HALF_UP).longValueExact();
            if (value < 0 || value > maxTotalKopecks) {
                throw DomainException.badRequest("MATERIAL_TOTAL_TOO_LARGE",
                    "Итоговая стоимость материала превышает допустимый предел.");
            }
            return value;
        } catch (ArithmeticException exception) {
            throw DomainException.badRequest("MATERIAL_TOTAL_TOO_LARGE",
                "Итоговая стоимость материала превышает допустимый предел.");
        }
    }

    public static BigDecimal kopecksToRubles(Long kopecks) {
        return kopecks == null ? null : BigDecimal.valueOf(kopecks, 2).setScale(2, RoundingMode.UNNECESSARY);
    }
}

