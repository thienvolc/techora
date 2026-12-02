package com.techora.order.application.service;

import com.techora.cart.dto.order.CartItemSnapshot;
import com.techora.cart.dto.order.CartSnapshot;
import com.techora.order.application.model.OrderPrice;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class OrderPricingServiceTest {

    private final OrderPricingService pricingService = new OrderPricingService();

    @Test
    void calculate_aggregatesSubtotalsAndTotalAccurately() {
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        CartSnapshot cart = new CartSnapshot(
                UUID.randomUUID(),
                "buyer",
                List.of(
                        new CartItemSnapshot(p1, "Keyboard", "KB-1", new BigDecimal("120.50"), 2),
                        new CartItemSnapshot(p2, "Mouse", "MS-1", new BigDecimal("49.00"), 1)
                )
        );

        OrderPrice price = pricingService.calculate(cart);

        assertThat(price.total()).isEqualByComparingTo("290.00");
        assertThat(price.subtotalByProductId().get(p1)).isEqualByComparingTo("241.00");
        assertThat(price.subtotalByProductId().get(p2)).isEqualByComparingTo("49.00");
    }

    @Test
    void calculate_mergesDuplicateProductLines() {
        UUID p1 = UUID.randomUUID();
        CartSnapshot cart = new CartSnapshot(
                UUID.randomUUID(),
                "buyer",
                List.of(
                        new CartItemSnapshot(p1, "Cable", "CB-1", new BigDecimal("10.00"), 2),
                        new CartItemSnapshot(p1, "Cable", "CB-1", new BigDecimal("10.00"), 3)
                )
        );

        OrderPrice price = pricingService.calculate(cart);

        assertThat(price.total()).isEqualByComparingTo("50.00");
        assertThat(price.subtotalByProductId()).hasSize(1);
        assertThat(price.subtotalByProductId().get(p1)).isEqualByComparingTo("50.00");
    }

    @Test
    void calculate_returnsZeroForEmptyCart() {
        CartSnapshot cart = new CartSnapshot(UUID.randomUUID(), "buyer", List.of());

        OrderPrice price = pricingService.calculate(cart);

        assertThat(price.total()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(price.subtotalByProductId()).isEmpty();
    }
}
