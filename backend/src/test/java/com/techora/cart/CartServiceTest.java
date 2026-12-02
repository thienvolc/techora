package com.techora.cart;

import com.techora.cart.dto.order.CartSnapshot;
import com.techora.cart.dto.request.AddCartItemRequest;
import com.techora.cart.dto.request.UpdateCartItemRequest;
import com.techora.cart.dto.response.CartView;
import com.techora.cart.entity.CartEntity;
import com.techora.cart.entity.CartItemEntity;
import com.techora.cart.mapper.CartMapper;
import com.techora.cart.repository.CartItemRepository;
import com.techora.cart.repository.CartRepository;
import com.techora.catalog.application.model.CatalogCategorySnapshot;
import com.techora.catalog.application.model.CatalogProductSnapshot;
import com.techora.catalog.application.service.ProductAvailabilityService;
import com.techora.catalog.domain.policy.ProductPurchasePolicy;
import com.techora.common.application.aop.BusinessException;
import com.techora.common.application.constant.ResponseCode;
import com.techora.inventory.application.service.InventoryStockQueryService;
import com.techora.user.UserService;
import com.techora.user.dto.UserSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CartServiceTest {

    @Mock
    private CartRepository repository;
    @Mock
    private CartItemRepository itemRepository;
    @Mock
    private CartMapper mapper;
    @Mock
    private UserService userService;
    @Mock
    private ProductAvailabilityService productAvailabilityService;
    @Mock
    private ProductPurchasePolicy productPurchasePolicy;
    @Mock
    private InventoryStockQueryService inventoryStockQueryService;

    @InjectMocks
    private CartService cartService;

    @Test
    void getCart_returnsExistingCartView() {
        UUID userId = UUID.randomUUID();
        CartEntity cart = newCart();
        CartView expected = mock(CartView.class);

        when(repository.findWithItemsByUserId(userId)).thenReturn(Optional.of(cart));
        when(mapper.toSnapshot(cart)).thenReturn(expected);

        CartView result = cartService.getCart(userId);

        assertThat(result).isSameAs(expected);
        verifyNoInteractions(userService);
    }

    @Test
    void getCart_createsNewCartWhenAbsent() {
        UUID userId = UUID.randomUUID();
        UserSnapshot user = mock(UserSnapshot.class);
        CartEntity newCart = newCart();
        CartView expected = mock(CartView.class);

        when(repository.findWithItemsByUserId(userId)).thenReturn(Optional.empty());
        when(userService.getSnapshotOrThrow(userId)).thenReturn(user);
        when(mapper.toEntity(user)).thenReturn(newCart);
        when(repository.save(newCart)).thenReturn(newCart);
        when(mapper.toSnapshot(newCart)).thenReturn(expected);

        CartView result = cartService.getCart(userId);

        assertThat(result).isSameAs(expected);
        verify(repository).save(newCart);
    }

    @Test
    void addItem_createsNewItemAndValidatesAvailableStock() {
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        CartEntity cart = newCart();
        CatalogProductSnapshot product = activeProductSnapshot(productId);
        CartItemEntity createdItem = CartItemEntity.builder()
                .id(UUID.randomUUID())
                .cart(cart)
                .quantity(0)
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
        CartView expected = mock(CartView.class);

        when(repository.findWithItemsByUserId(userId)).thenReturn(Optional.of(cart));
        when(productAvailabilityService.getLockedActiveProductOrThrow(productId)).thenReturn(product);
        when(itemRepository.findByCartIdAndProductId(cart.getId(), productId)).thenReturn(Optional.empty());
        when(mapper.toItemEntity(cart, product, 0)).thenReturn(createdItem);
        when(repository.save(cart)).thenReturn(cart);
        when(mapper.toSnapshot(cart)).thenReturn(expected);

        CartView result = cartService.addItem(userId, new AddCartItemRequest(productId, 3));

        assertThat(result).isSameAs(expected);
        assertThat(createdItem.getQuantity()).isEqualTo(3);
        assertThat(cart.getItems()).contains(createdItem);
        verify(inventoryStockQueryService).validateAvailableQuantity(productId, 3);
        verify(repository).save(cart);
    }

    @Test
    void addItem_incrementsQuantityWhenItemAlreadyExists() {
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        CartEntity cart = newCart();
        CatalogProductSnapshot product = activeProductSnapshot(productId);
        CartItemEntity existingItem = CartItemEntity.builder()
                .id(UUID.randomUUID())
                .cart(cart)
                .quantity(2)
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
        cart.getItems().add(existingItem);
        CartView expected = mock(CartView.class);

        when(repository.findWithItemsByUserId(userId)).thenReturn(Optional.of(cart));
        when(productAvailabilityService.getLockedActiveProductOrThrow(productId)).thenReturn(product);
        when(itemRepository.findByCartIdAndProductId(cart.getId(), productId)).thenReturn(Optional.of(existingItem));
        when(repository.save(cart)).thenReturn(cart);
        when(mapper.toSnapshot(cart)).thenReturn(expected);

        cartService.addItem(userId, new AddCartItemRequest(productId, 4));

        assertThat(existingItem.getQuantity()).isEqualTo(6);
        verify(inventoryStockQueryService).validateAvailableQuantity(productId, 6);
    }

    @Test
    void addItem_doesNotSaveWhenStockValidationFails() {
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        CartEntity cart = newCart();
        CatalogProductSnapshot product = activeProductSnapshot(productId);
        CartItemEntity existingItem = CartItemEntity.builder()
                .id(UUID.randomUUID())
                .cart(cart)
                .quantity(2)
                .build();

        when(repository.findWithItemsByUserId(userId)).thenReturn(Optional.of(cart));
        when(productAvailabilityService.getLockedActiveProductOrThrow(productId)).thenReturn(product);
        when(itemRepository.findByCartIdAndProductId(cart.getId(), productId)).thenReturn(Optional.of(existingItem));
        doThrow(new BusinessException(ResponseCode.INSUFFICIENT_STOCK))
                .when(inventoryStockQueryService).validateAvailableQuantity(productId, 5);

        assertThatThrownBy(() -> cartService.addItem(userId, new AddCartItemRequest(productId, 3)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResponseCode())
                .isEqualTo(ResponseCode.INSUFFICIENT_STOCK);

        assertThat(existingItem.getQuantity()).isEqualTo(2);
        verify(repository, never()).save(any());
    }

    @Test
    void updateItem_validatesAvailabilityAndStockThenUpdatesQuantity() {
        UUID userId = UUID.randomUUID();
        UUID itemId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        CartEntity cart = newCart();
        CartItemEntity item = CartItemEntity.builder().id(itemId).cart(cart).quantity(1).build();
        CatalogProductSnapshot product = activeProductSnapshot(productId);
        CartView expected = mock(CartView.class);

        when(itemRepository.findByIdAndCartUserId(itemId, userId)).thenReturn(Optional.of(item));
        when(mapper.toCatalogProductSnapshot(item)).thenReturn(product);
        when(repository.save(cart)).thenReturn(cart);
        when(mapper.toSnapshot(cart)).thenReturn(expected);

        CartView result = cartService.updateItem(userId, itemId, new UpdateCartItemRequest(5));

        assertThat(result).isSameAs(expected);
        assertThat(item.getQuantity()).isEqualTo(5);
        verify(productPurchasePolicy).validateAvailable(product);
        verify(inventoryStockQueryService).validateAvailableQuantity(productId, 5);
    }

    @Test
    void updateItem_throwsCartItemNotFoundWhenMissing() {
        UUID userId = UUID.randomUUID();
        UUID itemId = UUID.randomUUID();

        when(itemRepository.findByIdAndCartUserId(itemId, userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> cartService.updateItem(userId, itemId, new UpdateCartItemRequest(2)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResponseCode())
                .isEqualTo(ResponseCode.CART_ITEM_NOT_FOUND);
    }

    @Test
    void removeItem_removesItemFromCartAndSaves() {
        UUID userId = UUID.randomUUID();
        UUID itemId = UUID.randomUUID();
        CartEntity cart = newCart();
        CartItemEntity item = CartItemEntity.builder().id(itemId).cart(cart).quantity(1).build();
        cart.getItems().add(item);
        CartView expected = mock(CartView.class);

        when(itemRepository.findByIdAndCartUserId(itemId, userId)).thenReturn(Optional.of(item));
        when(repository.save(cart)).thenReturn(cart);
        when(mapper.toSnapshot(cart)).thenReturn(expected);

        CartView result = cartService.removeItem(userId, itemId);

        assertThat(result).isSameAs(expected);
        assertThat(cart.getItems()).isEmpty();
        verify(repository).save(cart);
    }

    @Test
    void clearCart_emptiesAllItemsAndSaves() {
        UUID userId = UUID.randomUUID();
        CartEntity cart = newCart();
        cart.getItems().add(CartItemEntity.builder().id(UUID.randomUUID()).cart(cart).quantity(2).build());
        CartView expected = mock(CartView.class);

        when(repository.findWithItemsByUserId(userId)).thenReturn(Optional.of(cart));
        when(repository.save(cart)).thenReturn(cart);
        when(mapper.toSnapshot(cart)).thenReturn(expected);

        CartView result = cartService.clearCart(userId);

        assertThat(result).isSameAs(expected);
        assertThat(cart.getItems()).isEmpty();
        verify(repository).save(cart);
    }

    @Test
    void getPlaceOrderCartSnapshot_validatesEveryItemPurchasableAndInStock() {
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        CartEntity cart = newCart();
        CartItemEntity item = CartItemEntity.builder().id(UUID.randomUUID()).cart(cart).quantity(3).build();
        cart.getItems().add(item);
        CatalogProductSnapshot product = activeProductSnapshot(productId);
        CartSnapshot expected = new CartSnapshot(userId, "alice", List.of());

        when(repository.findWithItemsByUserId(userId)).thenReturn(Optional.of(cart));
        when(mapper.toCatalogProductSnapshot(item)).thenReturn(product);
        when(mapper.toCartSnapshot(cart)).thenReturn(expected);

        CartSnapshot result = cartService.getPlaceOrderCartSnapshot(userId);

        assertThat(result).isSameAs(expected);
        verify(productPurchasePolicy).validatePurchasable(product);
        verify(inventoryStockQueryService).validateAvailableQuantity(productId, 3);
    }

    private CartEntity newCart() {
        return CartEntity.builder()
                .id(UUID.randomUUID())
                .items(new ArrayList<>())
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
    }

    private CatalogProductSnapshot activeProductSnapshot(UUID productId) {
        Instant now = Instant.now();
        CatalogCategorySnapshot cat = new CatalogCategorySnapshot(
                UUID.randomUUID(), "Laptops", "laptops", "desc", true, now, now);
        return new CatalogProductSnapshot(
                productId, "ThinkPad", "SKU-1", "thinkpad", "desc",
                BigDecimal.valueOf(1000), "ACTIVE", cat, now, now);
    }
}
