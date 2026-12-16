package com.trading.portfolio;

import com.trading.broker.BrokerOrderException;
import com.trading.signals.Signal;
import com.trading.signals.dto.BulkSignalResult;
import com.trading.users.User;
import com.trading.users.UserConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BulkOrderServiceTest {

    @Mock PortfolioEngine engine;
    @Mock PortfolioDbService db;
    @org.mockito.Spy UserTradeLock tradeLock = new UserTradeLock();
    @InjectMocks BulkOrderService bulkOrderService;

    private final UserConfig config = UserConfig.builder().user(User.builder().id(1L).build()).build();

    private void signals(Object... idSymbol) {
        for (int i = 0; i < idSymbol.length; i += 2) {
            Long id = (Long) idSymbol[i];
            when(db.getSignalById(id)).thenReturn(Optional.of(Signal.builder().id(id).symbol((String) idSymbol[i + 1]).build()));
        }
    }

    @Test
    @DisplayName("bulk takes the user's trade lock once; busy lock → 409 without placing anything")
    void placeOrders_lockBusy_throwsWithoutPlacing() {
        doThrow(new TradeLockBusyException()).when(tradeLock).callOrThrow(eq(1L), any(), any());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> bulkOrderService.placeOrders(config, List.of(3L)))
                .isInstanceOf(TradeLockBusyException.class);
        verifyNoInteractions(engine);
    }

    @Test
    @DisplayName("another user's personal signal is reported without its symbol")
    void placeOrders_otherUsersPersonalSignal_noSymbolLeak() {
        when(db.getSignalById(9L)).thenReturn(Optional.of(
                Signal.builder().id(9L).symbol("SECRET").ownerUserId(2L).build()));
        when(engine.placeOrderForSignal(config, 9L)).thenThrow(new IllegalArgumentException("Signal not found: 9"));

        BulkSignalResult result = bulkOrderService.placeOrders(config, List.of(9L));

        assertThat(result.results()).hasSize(1);
        assertThat(result.results().get(0).symbol()).isNull();
    }

    @Test
    @DisplayName("places orders in the order given and reports each outcome")
    void placeOrders_inOrder() {
        signals(3L, "TCS", 1L, "INFY", 2L, "WIPRO");
        when(engine.placeOrderForSignal(config, 3L)).thenReturn(30L);
        when(engine.placeOrderForSignal(config, 1L)).thenThrow(new IllegalStateException("You already hold INFY"));
        when(engine.placeOrderForSignal(config, 2L)).thenThrow(new BrokerOrderException("Insufficient funds"));

        BulkSignalResult result = bulkOrderService.placeOrders(config, List.of(3L, 1L, 2L));

        InOrder order = inOrder(engine);
        order.verify(engine).placeOrderForSignal(config, 3L);
        order.verify(engine).placeOrderForSignal(config, 1L);
        order.verify(engine).placeOrderForSignal(config, 2L);
        assertThat(result.results()).containsExactly(
                BulkSignalResult.Item.ok(3L, "TCS"),
                BulkSignalResult.Item.failed(1L, "INFY", "You already hold INFY"),
                BulkSignalResult.Item.failed(2L, "WIPRO", "Insufficient funds"));
    }

    @Test
    @DisplayName("keeps placing after a slot runs out so every signal gets a reason")
    void placeOrders_noSlots() {
        signals(1L, "TCS", 2L, "INFY");
        when(engine.placeOrderForSignal(config, 1L)).thenReturn(10L);
        when(engine.placeOrderForSignal(config, 2L)).thenThrow(new IllegalStateException("No free position slots (max 1)"));

        BulkSignalResult result = bulkOrderService.placeOrders(config, List.of(1L, 2L));

        assertThat(result.results().get(0).ok()).isTrue();
        assertThat(result.results().get(1).error()).isEqualTo("No free position slots (max 1)");
    }

    @Test
    @DisplayName("stops calling the broker once the Zerodha session has expired")
    void placeOrders_tokenExpiredSkipsRest() {
        signals(1L, "TCS", 2L, "INFY");
        when(engine.placeOrderForSignal(config, 1L))
                .thenThrow(new com.trading.broker.BrokerTokenException("Token expired"));

        BulkSignalResult result = bulkOrderService.placeOrders(config, List.of(1L, 2L));

        verify(engine, never()).placeOrderForSignal(config, 2L);
        assertThat(result.results().get(0).error()).isEqualTo("Token expired");
        assertThat(result.results().get(1).error()).isEqualTo(BulkOrderService.SKIPPED_TOKEN_EXPIRED);
    }
}
