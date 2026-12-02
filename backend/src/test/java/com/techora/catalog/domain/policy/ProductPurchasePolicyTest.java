package com.techora.catalog.domain.policy;

import com.techora.catalog.application.model.CatalogCategorySnapshot;
import com.techora.catalog.application.model.CatalogProductSnapshot;
import com.techora.common.application.aop.BusinessException;
import com.techora.common.application.constant.ResponseCode;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductPurchasePolicyTest {

    private final ProductPurchasePolicy policy = new ProductPurchasePolicy();

    @Test
    void validatePurchasable_passesForActiveProductAndActiveCategory() {
        CatalogProductSnapshot product = snapshot("ACTIVE", true);

        assertThatCode(() -> policy.validatePurchasable(product)).doesNotThrowAnyException();
    }

    @Test
    void validatePurchasable_throwsProductUnavailableWhenProductInactive() {
        CatalogProductSnapshot product = snapshot("INACTIVE", true);

        assertThatThrownBy(() -> policy.validatePurchasable(product))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResponseCode())
                .isEqualTo(ResponseCode.PRODUCT_UNAVAILABLE);
    }

    @Test
    void validateAvailable_throwsProductUnavailableWhenCategoryInactive() {
        CatalogProductSnapshot product = snapshot("ACTIVE", false);

        assertThatThrownBy(() -> policy.validateAvailable(product))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResponseCode())
                .isEqualTo(ResponseCode.PRODUCT_UNAVAILABLE);
    }

    private CatalogProductSnapshot snapshot(String status, boolean categoryActive) {
        Instant now = Instant.now();
        CatalogCategorySnapshot category = new CatalogCategorySnapshot(
                UUID.randomUUID(), "Tech", "tech", "desc", categoryActive, now, now);
        return new CatalogProductSnapshot(
                UUID.randomUUID(), "Phone", "PH-1", "phone", "desc",
                BigDecimal.valueOf(500), status, category, now, now);
    }
}
