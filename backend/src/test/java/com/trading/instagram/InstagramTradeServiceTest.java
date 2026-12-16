package com.trading.instagram;

import com.trading.instagram.dto.AddToSignalsResult;
import com.trading.instagram.dto.DeleteTradesResult;
import com.trading.instagram.dto.ImportResult;
import com.trading.instagram.dto.InstagramExportFile;
import com.trading.instagram.dto.InstagramExportTrade;
import com.trading.instagram.dto.InstagramQuote;
import com.trading.market.GoogleFinancePriceService;
import com.trading.signals.Signal;
import com.trading.signals.SignalRepository;
import com.trading.signals.SignalService;
import com.trading.signals.SignalSource;
import com.trading.signals.SignalStatus;
import com.trading.signals.StopLossBasis;
import com.trading.signals.dto.CreateSignalRequest;
import com.trading.signals.dto.SignalResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InstagramTradeServiceTest {

    @Mock InstagramTradeRepository tradeRepository;
    @Mock SignalRepository signalRepository;
    @Mock SignalService signalService;
    @Mock GoogleFinancePriceService priceService;
    @Mock PlatformTransactionManager txManager;

    private InstagramTradeService service;

    @BeforeEach
    void setUp() {
        lenient().when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new InstagramTradeService(tradeRepository, signalRepository, signalService, priceService, txManager);
    }

    private static InstagramExportTrade row(String symbol, String shortcode, int idx, String entry) {
        return new InstagramExportTrade(symbol, "D", "2026-12-03", "long",
                new BigDecimal(entry), new BigDecimal("801"), "DCB",
                List.of(new BigDecimal("978"), new BigDecimal("900")), null, null,
                shortcode, "https://www.instagram.com/p/" + shortcode + "/", "2026-12-03T04:00:00+00:00", idx, "cap");
    }

    private static InstagramExportFile file(InstagramExportTrade... rows) {
        return new InstagramExportFile(InstagramExportFile.FORMAT, 1, "2026-12-04T10:00:00", List.of(rows));
    }

    // --- quotes ---

    @Test
    @DisplayName("quotes fetches each distinct symbol once and leaves out symbols without a price")
    void quotes_returnsFetchedPrices() {
        when(tradeRepository.findDistinctSymbols()).thenReturn(List.of("FORTIS", "NOTREAL"));
        Map<String, BigDecimal> prices = new LinkedHashMap<>();
        prices.put("FORTIS", new BigDecimal("851.40"));
        when(priceService.getPricesFast(List.of("FORTIS", "NOTREAL"))).thenReturn(prices);

        assertThat(service.quotes()).containsExactly(new InstagramQuote("FORTIS", new BigDecimal("851.40")));
    }

    @Test
    @DisplayName("quotes is empty when there are no setups")
    void quotes_noSetups() {
        when(tradeRepository.findDistinctSymbols()).thenReturn(List.of());
        when(priceService.getPricesFast(List.of())).thenReturn(Map.of());

        assertThat(service.quotes()).isEmpty();
    }

    // --- import ---

    @Test
    @DisplayName("import adds new setups with normalized symbol, scaled prices and ascending targets")
    @SuppressWarnings("unchecked")
    void import_addsNewSetups() {
        when(tradeRepository.findAll()).thenReturn(List.of());

        ImportResult result = service.importExport(file(row(" fortis ", "ABC", 0, "839")));

        assertThat(result).isEqualTo(new ImportResult(1, 0, 0, 0));
        ArgumentCaptor<List<InstagramTrade>> saved = ArgumentCaptor.forClass(List.class);
        verify(tradeRepository).saveAll(saved.capture());
        InstagramTrade t = saved.getValue().get(0);
        assertThat(t.getSymbol()).isEqualTo("FORTIS");
        assertThat(t.getEntryLevel()).isEqualTo(new BigDecimal("839.00"));
        assertThat(t.getTargets()).containsExactly(new BigDecimal("900.00"), new BigDecimal("978.00"));
        assertThat(t.getPostUrl()).isEqualTo("https://www.instagram.com/p/ABC/");
    }

    @Test
    @DisplayName("import counts unchanged and updated rows and keeps the signal link on update")
    @SuppressWarnings("unchecked")
    void import_unchangedAndUpdated() {
        Signal linked = Signal.builder().id(5L).status(SignalStatus.ACTIVE).build();
        InstagramTrade same = InstagramTradeService.normalize(row("FORTIS", "ABC", 0, "839"));
        InstagramTrade changed = InstagramTradeService.normalize(row("TCS", "XYZ", 1, "3000"));
        changed.setId(2L);
        changed.setSignal(linked);
        when(tradeRepository.findAll()).thenReturn(List.of(same, changed));

        ImportResult result = service.importExport(file(
                row("FORTIS", "ABC", 0, "839"),
                row("TCS", "XYZ", 1, "3100")));

        assertThat(result).isEqualTo(new ImportResult(0, 1, 1, 0));
        ArgumentCaptor<List<InstagramTrade>> saved = ArgumentCaptor.forClass(List.class);
        verify(tradeRepository).saveAll(saved.capture());
        assertThat(saved.getValue()).hasSize(1);
        InstagramTrade updated = saved.getValue().get(0);
        assertThat(updated.getEntryLevel()).isEqualByComparingTo("3100");
        assertThat(updated.getSignal()).isSameAs(linked);
    }

    @Test
    @DisplayName("import skips rows without symbol, shortcode or image index, and drops non-Instagram URLs")
    @SuppressWarnings("unchecked")
    void import_skipsUnidentifiableRows() {
        when(tradeRepository.findAll()).thenReturn(List.of());
        InstagramExportTrade noSymbol = row("  ", "ABC", 0, "839");
        InstagramExportTrade noShortcode = row("FORTIS", null, 0, "839");
        InstagramExportTrade badUrl = new InstagramExportTrade("INFY", null, null, null, null, null, null, null,
                null, null, "Q1", "javascript:alert(1)", null, 0, null);

        ImportResult result = service.importExport(file(noSymbol, noShortcode, badUrl));

        assertThat(result).isEqualTo(new ImportResult(1, 0, 0, 2));
        ArgumentCaptor<List<InstagramTrade>> saved = ArgumentCaptor.forClass(List.class);
        verify(tradeRepository).saveAll(saved.capture());
        assertThat(saved.getValue().get(0).getPostUrl()).isNull();
        assertThat(saved.getValue().get(0).getTargets()).isEmpty();
    }

    @Test
    @DisplayName("import treats a repeated setup within one file as a single row")
    void import_duplicateInFile_countedOnce() {
        when(tradeRepository.findAll()).thenReturn(List.of());

        ImportResult result = service.importExport(file(row("FORTIS", "ABC", 0, "839"), row("FORTIS", "ABC", 0, "839")));

        assertThat(result).isEqualTo(new ImportResult(1, 0, 1, 0));
    }

    @Test
    @DisplayName("import rejects a file that is not a Breakout Desk export")
    void import_wrongFormat_throws() {
        InstagramExportFile other = new InstagramExportFile("something-else", 1, null, List.of());
        assertThatThrownBy(() -> service.importExport(other))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Not a Breakout Desk export");

        InstagramExportFile future = new InstagramExportFile(InstagramExportFile.FORMAT, 2, null, List.of());
        assertThatThrownBy(() -> service.importExport(future)).hasMessageContaining("Unsupported export version 2");
        verify(tradeRepository, never()).saveAll(anyList());
    }

    // --- add to signals ---

    private InstagramTrade stored(long id, String symbol) {
        InstagramTrade t = InstagramTradeService.normalize(row(symbol, "ABC", 0, "839"));
        t.setId(id);
        return t;
    }

    private static SignalResponse signalResponse(long id) {
        return new SignalResponse(id, "FORTIS", new BigDecimal("839"), new BigDecimal("801"), new BigDecimal("978"),
                new BigDecimal("3.6579"), SignalSource.INSTAGRAM, "IG:ABC#0:FORTIS", SignalStatus.ACTIVE,
                StopLossBasis.DAILY, null, LocalDateTime.now(), LocalDateTime.now(), false);
    }

    @Test
    @DisplayName("addToSignals creates an INSTAGRAM signal with the final target and links it")
    void addToSignals_createsAndLinks() {
        InstagramTrade t = stored(1L, "FORTIS");
        Signal ref = Signal.builder().id(10L).status(SignalStatus.ACTIVE).build();
        when(tradeRepository.findById(1L)).thenReturn(Optional.of(t));
        when(signalService.createFromSource(any(), eq(SignalSource.INSTAGRAM), eq("IG:ABC#0:FORTIS")))
                .thenReturn(signalResponse(10L));
        when(signalRepository.getReferenceById(10L)).thenReturn(ref);

        AddToSignalsResult result = service.addToSignals(List.of(1L));

        assertThat(result.results()).containsExactly(AddToSignalsResult.Item.ok(1L, "FORTIS", 10L));
        ArgumentCaptor<CreateSignalRequest> req = ArgumentCaptor.forClass(CreateSignalRequest.class);
        verify(signalService).createFromSource(req.capture(), any(), any());
        assertThat(req.getValue().target()).isEqualByComparingTo("978");
        assertThat(t.getSignal()).isSameAs(ref);
        verify(tradeRepository).save(t);
    }

    @Test
    @DisplayName("addToSignals reports per-row failures and still adds the others")
    void addToSignals_partialFailure() {
        InstagramTrade bad = stored(1L, "NOTREAL");
        InstagramTrade good = stored(2L, "FORTIS");
        when(tradeRepository.findById(1L)).thenReturn(Optional.of(bad));
        when(tradeRepository.findById(2L)).thenReturn(Optional.of(good));
        when(signalService.createFromSource(argThat(r -> r != null && r.symbol().equals("NOTREAL")), any(), any()))
                .thenThrow(new IllegalArgumentException("'NOTREAL' is not a valid NSE equity symbol."));
        when(signalService.createFromSource(argThat(r -> r != null && r.symbol().equals("FORTIS")), any(), any()))
                .thenReturn(signalResponse(11L));

        AddToSignalsResult result = service.addToSignals(new ArrayList<>(List.of(1L, 2L, 1L)));

        assertThat(result.results()).hasSize(2);
        assertThat(result.results().get(0)).isEqualTo(
                AddToSignalsResult.Item.failed(1L, "NOTREAL", "'NOTREAL' is not a valid NSE equity symbol."));
        assertThat(result.results().get(1).added()).isTrue();
        assertThat(bad.getSignal()).isNull();
    }

    @Test
    @DisplayName("deleteTrades removes the setup first, then its untraded signal")
    void deleteTrades_removesSetupThenSignal() {
        InstagramTrade t = stored(1L, "FORTIS");
        t.setSignal(Signal.builder().id(10L).status(SignalStatus.ACTIVE).build());
        when(tradeRepository.findById(1L)).thenReturn(Optional.of(t));
        when(tradeRepository.existsBySignalIdAndIdNot(10L, 1L)).thenReturn(false);

        DeleteTradesResult result = service.deleteTrades(List.of(1L));

        assertThat(result.results()).containsExactly(DeleteTradesResult.Item.ok(1L, "FORTIS"));
        var order = inOrder(tradeRepository, signalService);
        order.verify(tradeRepository).delete(t);
        order.verify(tradeRepository).flush();
        order.verify(signalService).deleteUnused(10L);
    }

    @Test
    @DisplayName("deleteTrades on a setup with no signal only deletes the setup")
    void deleteTrades_noSignal() {
        InstagramTrade t = stored(1L, "FORTIS");
        when(tradeRepository.findById(1L)).thenReturn(Optional.of(t));

        DeleteTradesResult result = service.deleteTrades(List.of(1L));

        assertThat(result.results().get(0).deleted()).isTrue();
        verify(tradeRepository).delete(t);
        verifyNoInteractions(signalService);
    }

    @Test
    @DisplayName("deleteTrades keeps a signal that another setup still points at")
    void deleteTrades_keepsSharedSignal() {
        InstagramTrade t = stored(1L, "FORTIS");
        t.setSignal(Signal.builder().id(10L).status(SignalStatus.ACTIVE).build());
        when(tradeRepository.findById(1L)).thenReturn(Optional.of(t));
        when(tradeRepository.existsBySignalIdAndIdNot(10L, 1L)).thenReturn(true);

        DeleteTradesResult result = service.deleteTrades(List.of(1L));

        assertThat(result.results().get(0).deleted()).isTrue();
        verify(signalService, never()).deleteUnused(any());
    }

    @Test
    @DisplayName("deleteTrades reports a refused signal and still deletes the others")
    void deleteTrades_partialFailure() {
        InstagramTrade traded = stored(1L, "FORTIS");
        traded.setSignal(Signal.builder().id(10L).status(SignalStatus.ACTIVE).build());
        InstagramTrade plain = stored(2L, "TCS");
        when(tradeRepository.findById(1L)).thenReturn(Optional.of(traded));
        when(tradeRepository.findById(2L)).thenReturn(Optional.of(plain));
        doThrow(new IllegalArgumentException("Signal 10 has a position")).when(signalService).deleteUnused(10L);

        DeleteTradesResult result = service.deleteTrades(new ArrayList<>(List.of(1L, 2L, 1L)));

        assertThat(result.results()).containsExactly(
                DeleteTradesResult.Item.failed(1L, "FORTIS", "Signal 10 has a position"),
                DeleteTradesResult.Item.ok(2L, "TCS"));
        verify(tradeRepository).delete(plain);
    }

    @Test
    @DisplayName("deleteTrades reports an unknown id")
    void deleteTrades_notFound() {
        when(tradeRepository.findById(9L)).thenReturn(Optional.empty());

        DeleteTradesResult result = service.deleteTrades(List.of(9L));

        assertThat(result.results()).containsExactly(
                DeleteTradesResult.Item.failed(9L, null, "Instagram trade not found"));
        verify(tradeRepository, never()).delete(any());
    }

    @Test
    @DisplayName("addToSignals refuses a setup that already has an active signal")
    void addToSignals_alreadyActive() {
        InstagramTrade t = stored(1L, "FORTIS");
        t.setSignal(Signal.builder().id(4L).status(SignalStatus.ACTIVE).build());
        when(tradeRepository.findById(1L)).thenReturn(Optional.of(t));

        AddToSignalsResult result = service.addToSignals(List.of(1L));

        assertThat(result.results().get(0).error()).contains("already an active signal (#4)");
        verifyNoInteractions(signalService);
    }

    @Test
    @DisplayName("addToSignals re-adds a setup whose earlier signal was cancelled")
    void addToSignals_cancelledSignal_canBeReAdded() {
        InstagramTrade t = stored(1L, "FORTIS");
        t.setSignal(Signal.builder().id(4L).status(SignalStatus.CANCELLED).build());
        when(tradeRepository.findById(1L)).thenReturn(Optional.of(t));
        when(signalService.createFromSource(any(), any(), any())).thenReturn(signalResponse(12L));

        assertThat(service.addToSignals(List.of(1L)).results().get(0).added()).isTrue();
    }

    @Test
    @DisplayName("addToSignals reports an unknown id")
    void addToSignals_unknownId() {
        when(tradeRepository.findById(99L)).thenReturn(Optional.empty());

        AddToSignalsResult.Item item = service.addToSignals(List.of(99L)).results().get(0);

        assertThat(item.added()).isFalse();
        assertThat(item.error()).isEqualTo("Instagram trade not found");
    }

    // --- nightly auto-add ---

    private InstagramTrade dated(long id, String symbol, String chartDate, String postDateUtc) {
        InstagramTrade t = stored(id, symbol);
        t.setChartDate(chartDate);
        t.setPostDateUtc(postDateUtc);
        return t;
    }

    @Test
    @DisplayName("addRecentToSignals adds setups from the last 7 days, newest per symbol, skipping active symbols")
    void addRecentToSignals_filtersAndDedupes() {
        InstagramTrade recent = dated(1L, "FORTIS", "2026-12-08", null);
        InstagramTrade olderSameSymbol = dated(2L, "FORTIS", "2026-12-04", null);
        InstagramTrade tooOld = dated(3L, "TCS", "2026-12-02", null);
        InstagramTrade undated = dated(4L, "INFY", null, null);
        InstagramTrade byPostDate = dated(5L, "HAL", "not a date", "2026-12-03T04:00:00+00:00");
        InstagramTrade alreadyActive = dated(6L, "BEL", "2026-12-09", null);
        when(tradeRepository.findBySignalIsNull())
                .thenReturn(List.of(olderSameSymbol, recent, tooOld, undated, byPostDate, alreadyActive));
        when(signalRepository.findByStatus(SignalStatus.ACTIVE))
                .thenReturn(List.of(Signal.builder().id(9L).symbol("bel").status(SignalStatus.ACTIVE).build()));
        when(tradeRepository.findById(1L)).thenReturn(Optional.of(recent));
        when(tradeRepository.findById(5L)).thenReturn(Optional.of(byPostDate));
        when(signalService.createFromSource(any(), any(), any())).thenReturn(signalResponse(20L));

        AddToSignalsResult result = service.addRecentToSignals(LocalDate.of(2026, 12, 10));

        assertThat(result.results()).extracting(AddToSignalsResult.Item::instagramTradeId).containsExactly(1L, 5L);
        assertThat(result.results()).allMatch(AddToSignalsResult.Item::added);
    }

    @Test
    @DisplayName("addRecentToSignals does nothing when there are no new setups")
    void addRecentToSignals_nothingNew() {
        when(tradeRepository.findBySignalIsNull()).thenReturn(List.of());
        when(signalRepository.findByStatus(SignalStatus.ACTIVE)).thenReturn(List.of());

        assertThat(service.addRecentToSignals(LocalDate.of(2026, 12, 10)).results()).isEmpty();
        verifyNoInteractions(signalService);
    }

    @Test
    @DisplayName("setupDate prefers the chart date and falls back to the post date")
    void setupDate_fallbacks() {
        assertThat(InstagramTradeService.setupDate(dated(1L, "A", "2026-12-01", "2026-11-30T10:00:00Z")))
                .isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(InstagramTradeService.setupDate(dated(1L, "A", null, "2026-11-30T10:00:00Z")))
                .isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(InstagramTradeService.setupDate(dated(1L, "A", "bad", "short"))).isNull();
    }
}
