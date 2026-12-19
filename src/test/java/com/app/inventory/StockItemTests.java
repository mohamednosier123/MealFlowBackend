package com.app.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.app.inventory.domain.StockItem;
import com.app.shared.ConflictException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StockItemTests {
    private StockItem stock(BigDecimal onHand, BigDecimal reserved) {
        return new StockItem(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "SKU-1", "Lunch", "portion",
                onHand, reserved, new BigDecimal("3"), true, Instant.now());
    }
    @Test void reserveReducesAvailableWithoutChangingOnHand() {
        var changed=stock(new BigDecimal("10"),new BigDecimal("2")).reserve(new BigDecimal("3"));
        assertThat(changed.onHand()).isEqualByComparingTo("10");
        assertThat(changed.reserved()).isEqualByComparingTo("5");
        assertThat(changed.available()).isEqualByComparingTo("5");
    }
    @Test void cannotReserveMoreThanAvailable() {
        assertThatThrownBy(() -> stock(new BigDecimal("10"),new BigDecimal("8")).reserve(new BigDecimal("3")))
                .isInstanceOf(ConflictException.class);
    }
    @Test void releaseRestoresAvailabilityAndCommitConsumesStock() {
        var original=stock(new BigDecimal("10"),new BigDecimal("4"));
        var released=original.release(new BigDecimal("2"),false);
        var committed=original.release(new BigDecimal("2"),true);
        assertThat(released.onHand()).isEqualByComparingTo("10");
        assertThat(released.reserved()).isEqualByComparingTo("2");
        assertThat(committed.onHand()).isEqualByComparingTo("8");
        assertThat(committed.reserved()).isEqualByComparingTo("2");
    }
    @Test void adjustmentCannotConsumeReservedUnits() {
        assertThatThrownBy(() -> stock(new BigDecimal("10"),new BigDecimal("4")).adjust(new BigDecimal("-7")))
                .isInstanceOf(ConflictException.class);
    }
}
