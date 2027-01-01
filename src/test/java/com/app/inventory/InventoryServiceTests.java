package com.app.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.app.inventory.application.InventoryService;
import com.app.inventory.domain.Reservation;
import com.app.inventory.domain.StockItem;
import com.app.inventory.domain.StockRepository;
import com.app.ordering.OrderLineView;
import com.app.ordering.OrderStatus;
import com.app.ordering.OrderView;
import com.app.ordering.PaymentStatus;
import com.app.vendor.VendorApi;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.mockito.ArgumentCaptor;

class InventoryServiceTests {
    @Test
    void duplicateLinesAreAggregatedBeforeLockingAndReservingStock() {
        StockRepository repository = mock(StockRepository.class);
        VendorApi vendors = mock(VendorApi.class);
        InventoryService service = new InventoryService(repository, vendors);
        UUID tenant = UUID.randomUUID(), stockId = UUID.randomUUID(), orderId = UUID.randomUUID();
        StockItem item = new StockItem(stockId, UUID.randomUUID(), UUID.randomUUID(), "SKU", "Meal", "portion",
                new BigDecimal("10"), BigDecimal.ZERO, BigDecimal.ZERO, true, Instant.now());
        when(repository.findReservationByOrder(tenant, orderId)).thenReturn(Optional.empty());
        when(repository.find(tenant, stockId, true)).thenReturn(Optional.of(item));
        when(repository.save(eq(tenant), any(StockItem.class))).thenAnswer(invocation -> invocation.getArgument(1));
        when(repository.saveReservation(eq(tenant), any(Reservation.class))).thenAnswer(invocation -> invocation.getArgument(1));

        var result = service.reserve(tenant, orderId, List.of(
                new StockReservationView.Line(stockId, null, new BigDecimal("2")),
                new StockReservationView.Line(stockId, null, new BigDecimal("3"))));

        assertThat(result.status()).isEqualTo("RESERVED");
        assertThat(result.lines()).hasSize(1);
        assertThat(result.lines().get(0).quantity()).isEqualByComparingTo("5");
        ArgumentCaptor<StockItem> stockCaptor = ArgumentCaptor.forClass(StockItem.class);
        verify(repository).save(eq(tenant), stockCaptor.capture());
        assertThat(stockCaptor.getValue().reserved()).isEqualByComparingTo("5");
        verify(repository, never()).saveMovement(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void crossingLowStockThresholdPublishesManagerAlertEvent() {
        StockRepository repository=mock(StockRepository.class);
        VendorApi vendors=mock(VendorApi.class);
        ApplicationEventPublisher events=mock(ApplicationEventPublisher.class);
        InventoryService service=new InventoryService(repository,vendors,events);
        UUID tenant=UUID.randomUUID(),stockId=UUID.randomUUID(),orderId=UUID.randomUUID(),vendorId=UUID.randomUUID(),menuId=UUID.randomUUID();
        StockItem item=new StockItem(stockId,vendorId,menuId,"SKU","Meal","portion",
            new BigDecimal("10"),BigDecimal.ZERO,new BigDecimal("3"),true,Instant.now());
        when(repository.findReservationByOrder(tenant,orderId)).thenReturn(Optional.empty());
        when(repository.find(tenant,stockId,true)).thenReturn(Optional.of(item));
        when(repository.save(eq(tenant),any(StockItem.class))).thenAnswer(invocation->invocation.getArgument(1));
        when(repository.saveReservation(eq(tenant),any(Reservation.class))).thenAnswer(invocation->invocation.getArgument(1));

        service.reserve(tenant,orderId,List.of(new StockReservationView.Line(stockId,"Meal",new BigDecimal("8"))));

        verify(events).publishEvent(any(InventoryLowStockEvent.class));
    }

    @Test
    void stockManagedOrderMustHaveInventoryForEveryLine() {
        StockRepository repository = mock(StockRepository.class);
        InventoryService service = new InventoryService(repository, mock(VendorApi.class));
        UUID tenant = UUID.randomUUID(), vendor = UUID.randomUUID(), order = UUID.randomUUID();
        UUID itemA = UUID.randomUUID(), itemB = UUID.randomUUID();
        StockItem stock = new StockItem(UUID.randomUUID(), vendor, itemA, "A", "Meal A", "portion",
                new BigDecimal("10"), BigDecimal.ZERO, BigDecimal.ZERO, true, Instant.now());
        when(repository.findByVendorAndMenuItem(tenant, vendor, itemA)).thenReturn(Optional.of(stock));
        when(repository.findByVendorAndMenuItem(tenant, vendor, itemB)).thenReturn(Optional.empty());
        OrderView orderView = new OrderView(order, UUID.randomUUID(), "Employee", vendor, "Vendor", OrderStatus.SUBMITTED,
                PaymentStatus.UNPAID, List.of(new OrderLineView(itemA, "Meal A", null, 1, null),
                new OrderLineView(itemB, "Meal B", null, 1, null)), null, null, null, null, null, Instant.now(), null, null, null, null, null, null, null, true, true, java.util.List.of(), null, null, null);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.reserveForOrder(tenant, orderView))
                .isInstanceOf(com.app.shared.ConflictException.class)
                .hasMessageContaining("every menu item");
        verify(repository, never()).save(eq(tenant), any(StockItem.class));
    }

}
