package com.snowops.common;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MoneySupportTest {
    @Test
    void rejectsRublesThatCannotBeRepresentedAsKopecks() {
        assertThatThrownBy(() -> MoneySupport.rublesToKopecks(Long.MAX_VALUE))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("MONEY_AMOUNT_TOO_LARGE");
    }

    @Test
    void calculatesBoundedMaterialTotal() {
        assertThat(MoneySupport.materialTotalKopecks(new BigDecimal("2.500"), 1_000, 10_000))
            .isEqualTo(2_500);
        assertThatThrownBy(() -> MoneySupport.materialTotalKopecks(new BigDecimal("1000000000"),
            1_000_000_000_000L, 1_000_000_000_000L))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("MATERIAL_TOTAL_TOO_LARGE");
    }
}
