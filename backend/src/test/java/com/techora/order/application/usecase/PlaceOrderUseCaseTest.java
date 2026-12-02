package com.techora.order.application.usecase;

import com.techora.cart.CartService;
import com.techora.cart.dto.order.CartItemSnapshot;
import com.techora.cart.dto.order.CartSnapshot;
import com.techora.common.application.aop.BusinessException;
import com.techora.common.application.constant.ResponseCode;
import com.techora.idempotency.command.IdempotencyCommand;
import com.techora.idempotency.IdempotencyCommandExecutor;
import com.techora.order.application.command.CreateOrderCommand;
import com.techora.order.application.command.PlaceOrderCommand;
import com.techora.order.application.mapper.PlaceOrderMapper;
import com.techora.order.application.model.OrderPrice;
import com.techora.order.application.model.PlaceOrderView;
import com.techora.order.application.port.inventory.OrderInventoryPort;
import com.techora.order.application.port.inventory.ReserveOrderInventoryCommand;
import com.techora.order.application.port.payment.InitiateOrderPaymentCommand;
import com.techora.order.application.port.payment.InitiatedOrderPayment;
import com.techora.order.application.port.payment.PaymentInitiationPort;
import com.techora.order.application.service.OrderCreator;
import com.techora.order.application.service.OrderPricingService;
import com.techora.order.application.service.OrderStatusService;
import com.techora.order.application.service.PlaceOrderIdempotencyFactory;
import com.techora.order.domain.entity.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.techora.idempotency.service.IdempotentCommandHandler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PlaceOrderUseCaseTest {

    @Mock
    private OrderCreator orderCreator;
    @Mock
    private OrderStatusService orderStatusService;
    @Mock
    private OrderPricingService orderPricingService;
    @Mock
    private CartService cartService;
    @Mock
    private OrderInventoryPort orderInventoryPort;
    @Mock
    private PaymentInitiationPort paymentInitiationPort;
    @Mock
    private IdempotencyCommandExecutor idempotencyCommandExecutor;
    @Mock
    private PlaceOrderIdempotencyFactory placeOrderIdempotencyFactory;
    @Mock
    private PlaceOrderMapper mapper;

    @InjectMocks
    private PlaceOrderUseCase placeOrderUseCase;

    @Test
    @SuppressWarnings("unchecked")
    void execute_orchestratesOrderCreationInventoryReservationPaymentAndCartClear() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        PlaceOrderCommand command = new PlaceOrderCommand(userId, "127.0.0.1", "idem-key-1");
        IdempotencyCommand<PlaceOrderView> idemCommand = mock(IdempotencyCommand.class);
        CartSnapshot cart = new CartSnapshot(
                userId, "buyer",
                List.of(new CartItemSnapshot(productId, "Item", "SKU-1", BigDecimal.TEN, 2))
        );
        OrderPrice orderPrice = new OrderPrice(BigDecimal.valueOf(20), Map.of(productId, BigDecimal.valueOf(20)));
        CreateOrderCommand createOrderCommand = mock(CreateOrderCommand.class);
        Order placedOrder = mock(Order.class);
        Order reservedOrder = mock(Order.class);
        ReserveOrderInventoryCommand reserveCmd = mock(ReserveOrderInventoryCommand.class);
        InitiateOrderPaymentCommand initPayCmd = mock(InitiateOrderPaymentCommand.class);
        InitiatedOrderPayment initiatedPayment = mock(InitiatedOrderPayment.class);
        PlaceOrderView expectedView = mock(PlaceOrderView.class);

        when(placeOrderIdempotencyFactory.create(command)).thenReturn(idemCommand);
        when(idempotencyCommandExecutor.execute(eq(idemCommand), any(IdempotentCommandHandler.class)))
                .thenAnswer(inv -> ((IdempotentCommandHandler<PlaceOrderView>) inv.getArgument(1)).handle());
        when(cartService.getPlaceOrderCartSnapshot(userId)).thenReturn(cart);
        when(orderPricingService.calculate(cart)).thenReturn(orderPrice);
        when(mapper.toCreateOrderCommand(cart, orderPrice)).thenReturn(createOrderCommand);
        when(orderCreator.create(createOrderCommand)).thenReturn(placedOrder);
        when(placedOrder.getId()).thenReturn(orderId);
        when(mapper.toReserveInventoryCommand(placedOrder)).thenReturn(reserveCmd);
        when(orderStatusService.markStockReserved(orderId)).thenReturn(reservedOrder);
        when(mapper.toInitiateOrderPaymentCommand(reservedOrder, command)).thenReturn(initPayCmd);
        when(paymentInitiationPort.initiate(initPayCmd)).thenReturn(initiatedPayment);
        when(mapper.toPlaceOrderView(reservedOrder, initiatedPayment)).thenReturn(expectedView);

        PlaceOrderView result = placeOrderUseCase.execute(command);

        assertThat(result).isSameAs(expectedView);
        verify(orderInventoryPort).reserve(reserveCmd);
        verify(paymentInitiationPort).initiate(initPayCmd);
        verify(cartService).clearCart(userId);
    }

    @Test
    @SuppressWarnings("unchecked")
    void execute_throwsCartEmptyAndDoesNotCreateOrderOrReserveStock() {
        UUID userId = UUID.randomUUID();
        PlaceOrderCommand command = new PlaceOrderCommand(userId, "127.0.0.1", "idem-key-empty");
        IdempotencyCommand<PlaceOrderView> idemCommand = mock(IdempotencyCommand.class);
        CartSnapshot emptyCart = new CartSnapshot(userId, "buyer", List.of());

        when(placeOrderIdempotencyFactory.create(command)).thenReturn(idemCommand);
        when(idempotencyCommandExecutor.execute(eq(idemCommand), any(IdempotentCommandHandler.class)))
                .thenAnswer(inv -> ((IdempotentCommandHandler<PlaceOrderView>) inv.getArgument(1)).handle());
        when(cartService.getPlaceOrderCartSnapshot(userId)).thenReturn(emptyCart);

        assertThatThrownBy(() -> placeOrderUseCase.execute(command))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResponseCode())
                .isEqualTo(ResponseCode.CART_EMPTY);

        verifyNoInteractions(orderCreator, orderInventoryPort, paymentInitiationPort);
        verify(cartService, never()).clearCart(any());
    }
}
