package com.techora.catalog.application.service;

import com.techora.catalog.application.model.ProductView;
import com.techora.catalog.application.port.inventory.CatalogInventoryPort;
import com.techora.catalog.application.port.inventory.CatalogInventoryStock;
import com.techora.catalog.controller.request.CreateProductRequest;
import com.techora.catalog.controller.request.ProductRequest;
import com.techora.catalog.domain.entity.CategoryEntity;
import com.techora.catalog.domain.entity.ProductEntity;
import com.techora.catalog.domain.valueobject.ProductStatus;
import com.techora.catalog.persistence.mapper.ProductMapper;
import com.techora.catalog.persistence.repository.ProductRepository;
import com.techora.catalog.projection.event.ProductProjectionChangedEvent;
import com.techora.catalog.projection.event.ProductProjectionDeletedEvent;
import com.techora.catalog.projection.dto.ProductProjectionSnapshot;
import com.techora.common.application.aop.BusinessException;
import com.techora.common.application.constant.ResponseCode;
import com.techora.common.domain.event.InternalEventPublisher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProductAdminServiceTest {

    @Mock
    private ProductRepository repository;
    @Mock
    private ProductMapper mapper;
    @Mock
    private CatalogInventoryPort catalogInventoryPort;
    @Mock
    private InternalEventPublisher internalEventPublisher;
    @Mock
    private CategoryService categoryService;

    @InjectMocks
    private ProductAdminService productAdminService;

    @Test
    void create_savesProductInitializesStockAndPublishesProjectionEvent() {
        UUID categoryId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        CreateProductRequest request = new CreateProductRequest(
                "Mechanical Keyboard", "KB-001", "Tactile", BigDecimal.valueOf(150), 25, categoryId, "active");
        CategoryEntity category = CategoryEntity.builder().id(categoryId).name("Peripherals").active(true).build();
        ProductEntity entity = ProductEntity.builder().id(productId).name("Mechanical Keyboard").slug("mechanical-keyboard").build();
        CatalogInventoryStock stock = new CatalogInventoryStock(productId, 25, 0, 25, Instant.now());
        ProductProjectionSnapshot projectionSnapshot = mock(ProductProjectionSnapshot.class);
        ProductView expectedView = mock(ProductView.class);

        when(repository.existsBySkuIgnoreCaseOrSlug("KB-001", "mechanical-keyboard")).thenReturn(false);
        when(categoryService.getCategoryOrThrow(categoryId)).thenReturn(category);
        when(mapper.toEntity(request, category, "mechanical-keyboard", ProductStatus.ACTIVE)).thenReturn(entity);
        when(repository.save(entity)).thenReturn(entity);
        when(catalogInventoryPort.initializeProductStock(productId, 25)).thenReturn(stock);
        when(mapper.toProjectionSnapshot(entity, 25)).thenReturn(projectionSnapshot);
        when(mapper.toView(entity, 25)).thenReturn(expectedView);

        ProductView result = productAdminService.create(request);

        assertThat(result).isSameAs(expectedView);
        verify(catalogInventoryPort).initializeProductStock(productId, 25);
        verify(internalEventPublisher).publish(any(ProductProjectionChangedEvent.class));
    }

    @Test
    void create_throwsProductAlreadyExistsWhenSkuOrSlugTaken() {
        CreateProductRequest request = new CreateProductRequest(
                "Mechanical Keyboard", "KB-001", "Tactile", BigDecimal.valueOf(150), 10, UUID.randomUUID(), "ACTIVE");

        when(repository.existsBySkuIgnoreCaseOrSlug("KB-001", "mechanical-keyboard")).thenReturn(true);

        assertThatThrownBy(() -> productAdminService.create(request))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResponseCode())
                .isEqualTo(ResponseCode.PRODUCT_ALREADY_EXISTS);

        verifyNoInteractions(catalogInventoryPort, internalEventPublisher);
    }

    @Test
    void create_throwsInvalidProductStatusWhenStatusUnknown() {
        UUID categoryId = UUID.randomUUID();
        CreateProductRequest request = new CreateProductRequest(
                "Mouse", "MS-001", "Wireless", BigDecimal.valueOf(50), 10, categoryId, "UNKNOWN_STATE");

        when(repository.existsBySkuIgnoreCaseOrSlug("MS-001", "mouse")).thenReturn(false);
        when(categoryService.getCategoryOrThrow(categoryId)).thenReturn(CategoryEntity.builder().id(categoryId).build());

        assertThatThrownBy(() -> productAdminService.create(request))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResponseCode())
                .isEqualTo(ResponseCode.INVALID_PRODUCT_STATUS);
    }

    @Test
    void get_returnsProductViewWithInventoryQuantityOnHand() {
        UUID productId = UUID.randomUUID();
        ProductEntity entity = ProductEntity.builder().id(productId).name("Monitor").build();
        ProductView expectedView = mock(ProductView.class);

        when(repository.findWithCategoryById(productId)).thenReturn(Optional.of(entity));
        when(catalogInventoryPort.getQuantityOnHand(productId)).thenReturn(42);
        when(mapper.toView(entity, 42)).thenReturn(expectedView);

        ProductView result = productAdminService.get(productId);

        assertThat(result).isSameAs(expectedView);
    }

    @Test
    void get_throwsProductNotFoundWhenMissing() {
        UUID productId = UUID.randomUUID();
        when(repository.findWithCategoryById(productId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> productAdminService.get(productId))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResponseCode())
                .isEqualTo(ResponseCode.PRODUCT_NOT_FOUND);
    }

    @Test
    void update_updatesProductAndPublishesEventWithPreviousSlug() {
        UUID productId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        ProductEntity existing = ProductEntity.builder()
                .id(productId)
                .name("Old Name")
                .slug("old-name")
                .sku("OLD-1")
                .status(ProductStatus.ACTIVE)
                .build();
        CategoryEntity category = CategoryEntity.builder().id(categoryId).name("Audio").active(true).build();
        ProductRequest request = new ProductRequest(
                "New Name", "NEW-1", "Updated", BigDecimal.valueOf(200), categoryId, "INACTIVE");
        ProductProjectionSnapshot projectionSnapshot = mock(ProductProjectionSnapshot.class);
        ProductView expectedView = mock(ProductView.class);

        when(repository.existsBySkuIgnoreCaseOrSlugAndIdNot("NEW-1", "new-name", productId)).thenReturn(false);
        when(repository.findWithCategoryById(productId)).thenReturn(Optional.of(existing));
        when(categoryService.getCategoryOrThrow(categoryId)).thenReturn(category);
        when(repository.save(existing)).thenReturn(existing);
        when(catalogInventoryPort.getAvailableQuantity(productId)).thenReturn(15);
        when(catalogInventoryPort.getQuantityOnHand(productId)).thenReturn(20);
        when(mapper.toProjectionSnapshot(existing, 15)).thenReturn(projectionSnapshot);
        when(mapper.toView(existing, 20)).thenReturn(expectedView);

        ProductView result = productAdminService.update(productId, request);

        assertThat(result).isSameAs(expectedView);
        assertThat(existing.getName()).isEqualTo("New Name");
        assertThat(existing.getSlug()).isEqualTo("new-name");
        assertThat(existing.getStatus()).isEqualTo(ProductStatus.INACTIVE);

        ArgumentCaptor<ProductProjectionChangedEvent> eventCaptor =
                ArgumentCaptor.forClass(ProductProjectionChangedEvent.class);
        verify(internalEventPublisher).publish(eventCaptor.capture());
        assertThat(eventCaptor.getValue().previousSlug()).isEqualTo("old-name");
    }

    @Test
    void update_throwsWhenDuplicateSkuOrSlugExistsOnOtherProduct() {
        UUID productId = UUID.randomUUID();
        ProductRequest request = new ProductRequest(
                "Dup Name", "DUP-1", "Desc", BigDecimal.TEN, UUID.randomUUID(), "ACTIVE");

        when(repository.existsBySkuIgnoreCaseOrSlugAndIdNot("DUP-1", "dup-name", productId)).thenReturn(true);

        assertThatThrownBy(() -> productAdminService.update(productId, request))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResponseCode())
                .isEqualTo(ResponseCode.PRODUCT_ALREADY_EXISTS);
    }

    @Test
    void delete_deletesEntityAndPublishesProjectionDeletedEvent() {
        UUID productId = UUID.randomUUID();
        ProductEntity existing = ProductEntity.builder().id(productId).slug("delete-me").build();

        when(repository.findWithCategoryById(productId)).thenReturn(Optional.of(existing));

        productAdminService.delete(productId);

        verify(repository).delete(existing);
        ArgumentCaptor<ProductProjectionDeletedEvent> eventCaptor =
                ArgumentCaptor.forClass(ProductProjectionDeletedEvent.class);
        verify(internalEventPublisher).publish(eventCaptor.capture());
        assertThat(eventCaptor.getValue().productId()).isEqualTo(productId);
        assertThat(eventCaptor.getValue().slug()).isEqualTo("delete-me");
    }
}
