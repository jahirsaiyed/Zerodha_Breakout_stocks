package com.trading.instagram;

import com.trading.instagram.dto.AddToSignalsResult;
import com.trading.notifications.NotificationService;
import com.trading.users.UserConfigRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InstagramAutoAddSchedulerTest {

    @Mock UserConfigRepository userConfigRepository;
    @Mock InstagramTradeService instagramTradeService;
    @Mock NotificationService notificationService;
    @InjectMocks InstagramAutoAddScheduler scheduler;

    @Test
    @DisplayName("does nothing when no user has auto-add switched on")
    void noOptedInUsers_skips() {
        when(userConfigRepository.findUserIdsWithAutoAddInstagramSignals()).thenReturn(List.of());

        scheduler.addRecentSetups();

        verifyNoInteractions(instagramTradeService, notificationService);
    }

    @Test
    @DisplayName("adds recent setups and tells every opted-in user what was added")
    void optedIn_addsAndNotifies() {
        when(userConfigRepository.findUserIdsWithAutoAddInstagramSignals()).thenReturn(List.of(1L, 2L));
        when(userConfigRepository.existsAdminWithAutoAddInstagramSignals()).thenReturn(true);
        when(instagramTradeService.addRecentToSignals(any())).thenReturn(new AddToSignalsResult(List.of(
                AddToSignalsResult.Item.ok(10L, "FORTIS", 100L),
                AddToSignalsResult.Item.failed(11L, "NOTREAL", "not a valid NSE equity symbol"))));

        scheduler.addRecentSetups();

        String expected = "Instagram: added 1 new signal overnight\nFORTIS"
                + "\n1 setup could not be added (see the Instagram page)";
        verify(notificationService).notifyUser(1L, expected);
        verify(notificationService).notifyUser(2L, expected);
    }

    @Test
    @DisplayName("only regular users opted in: nothing is added (signals are shared, admins decide)")
    void onlyNonAdminsOptedIn_skips() {
        when(userConfigRepository.findUserIdsWithAutoAddInstagramSignals()).thenReturn(List.of(2L));
        when(userConfigRepository.existsAdminWithAutoAddInstagramSignals()).thenReturn(false);

        scheduler.addRecentSetups();

        verifyNoInteractions(instagramTradeService, notificationService);
    }

    @Test
    @DisplayName("sends no message when nothing was added")
    void nothingAdded_noMessage() {
        when(userConfigRepository.findUserIdsWithAutoAddInstagramSignals()).thenReturn(List.of(1L));
        when(userConfigRepository.existsAdminWithAutoAddInstagramSignals()).thenReturn(true);
        when(instagramTradeService.addRecentToSignals(any())).thenReturn(new AddToSignalsResult(List.of()));

        scheduler.addRecentSetups();

        verifyNoInteractions(notificationService);
    }

    @Test
    @DisplayName("a failed notice for one user does not stop the others")
    void notifyFailure_continues() {
        when(userConfigRepository.findUserIdsWithAutoAddInstagramSignals()).thenReturn(List.of(1L, 2L));
        when(userConfigRepository.existsAdminWithAutoAddInstagramSignals()).thenReturn(true);
        when(instagramTradeService.addRecentToSignals(any())).thenReturn(new AddToSignalsResult(List.of(
                AddToSignalsResult.Item.ok(10L, "FORTIS", 100L), AddToSignalsResult.Item.ok(12L, "HAL", 101L))));
        doThrow(new RuntimeException("telegram down")).when(notificationService).notifyUser(eq(1L), any());

        scheduler.addRecentSetups();

        verify(notificationService).notifyUser(2L, "Instagram: added 2 new signals overnight\nFORTIS, HAL");
    }

    @Test
    @DisplayName("message pluralises and leaves out the failure line when nothing failed")
    void message_format() {
        assertThat(InstagramAutoAddScheduler.message(List.of(AddToSignalsResult.Item.ok(1L, "TCS", 5L)), 2))
                .isEqualTo("Instagram: added 1 new signal overnight\nTCS"
                        + "\n2 setups could not be added (see the Instagram page)");
    }
}
