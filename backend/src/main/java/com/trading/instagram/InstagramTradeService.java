package com.trading.instagram;

import com.trading.instagram.dto.AddToSignalsResult;
import com.trading.instagram.dto.DeleteTradesResult;
import com.trading.instagram.dto.ImportResult;
import com.trading.instagram.dto.InstagramExportFile;
import com.trading.instagram.dto.InstagramExportTrade;
import com.trading.instagram.dto.InstagramQuote;
import com.trading.instagram.dto.InstagramTradeResponse;
import com.trading.market.GoogleFinancePriceService;
import com.trading.signals.SignalRepository;
import com.trading.signals.SignalService;
import com.trading.signals.SignalSource;
import com.trading.signals.SignalStatus;
import com.trading.signals.dto.SignalResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
public class InstagramTradeService {

    static final String INSTAGRAM_URL_PREFIX = "https://www.instagram.com/";
    private static final int MAX_TARGETS = 20;
    /** The nightly auto-add ignores setups older than this, so a first run doesn't add months-old ideas. */
    static final int AUTO_ADD_MAX_AGE_DAYS = 7;

    private final InstagramTradeRepository tradeRepository;
    private final SignalRepository signalRepository;
    private final SignalService signalService;
    private final GoogleFinancePriceService priceService;
    private final TransactionTemplate tx;

    public InstagramTradeService(InstagramTradeRepository tradeRepository, SignalRepository signalRepository,
                                 SignalService signalService, GoogleFinancePriceService priceService,
                                 PlatformTransactionManager txManager) {
        this.tradeRepository = tradeRepository;
        this.signalRepository = signalRepository;
        this.signalService = signalService;
        this.priceService = priceService;
        this.tx = new TransactionTemplate(txManager);
    }

    @Transactional(readOnly = true)
    public List<InstagramTradeResponse> list() {
        return tradeRepository.findAllWithSignal().stream().map(InstagramTradeResponse::from).toList();
    }

    /**
     * Current price of every symbol on the tab, fetched in parallel from Google Finance.
     * Symbols whose price could not be fetched are left out.
     */
    public List<InstagramQuote> quotes() {
        List<String> symbols = tradeRepository.findDistinctSymbols();
        return priceService.getPricesFast(symbols).entrySet().stream()
                .map(e -> new InstagramQuote(e.getKey(), e.getValue()))
                .toList();
    }

    /** Upserts every setup in the file, keyed by post shortcode + image index + symbol. Never deletes. */
    @Transactional
    public ImportResult importExport(InstagramExportFile file) {
        validateHeader(file);
        Map<String, InstagramTrade> existing = tradeRepository.findAll().stream()
                .collect(Collectors.toMap(InstagramTradeService::key, Function.identity(), (a, b) -> a));
        int added = 0, updated = 0, unchanged = 0, skipped = 0;
        List<InstagramTrade> toSave = new ArrayList<>();

        for (InstagramExportTrade row : file.trades()) {
            InstagramTrade incoming = row == null ? null : normalize(row);
            if (incoming == null) {
                skipped++;
                continue;
            }
            InstagramTrade current = existing.get(key(incoming));
            if (current == null) {
                existing.put(key(incoming), incoming);
                toSave.add(incoming);
                added++;
            } else if (sameContent(current, incoming)) {
                unchanged++;
            } else {
                copyContent(incoming, current);
                toSave.add(current);
                updated++;
            }
        }
        tradeRepository.saveAll(toSave);
        log.info("[INSTAGRAM] import — added={} updated={} unchanged={} skipped={}", added, updated, unchanged, skipped);
        return new ImportResult(added, updated, unchanged, skipped);
    }

    /**
     * Creates one signal per selected setup. Each runs in its own transaction, so a setup with
     * an unknown NSE symbol or missing level is reported without blocking the rest.
     */
    public AddToSignalsResult addToSignals(List<Long> ids) {
        List<AddToSignalsResult.Item> results = new ArrayList<>();
        for (Long id : new LinkedHashSet<>(ids)) {
            results.add(addOne(id));
        }
        return new AddToSignalsResult(List.copyOf(results));
    }

    /**
     * Deletes each selected setup together with the signal made from it. A setup whose signal has
     * a position (open or closed) is refused and reported, and the others still go ahead.
     */
    public DeleteTradesResult deleteTrades(List<Long> ids) {
        List<DeleteTradesResult.Item> results = new ArrayList<>();
        for (Long id : new LinkedHashSet<>(ids)) {
            results.add(deleteOne(id));
        }
        return new DeleteTradesResult(List.copyOf(results));
    }

    private DeleteTradesResult.Item deleteOne(Long id) {
        String symbol = tradeRepository.findById(id).map(InstagramTrade::getSymbol).orElse(null);
        try {
            tx.executeWithoutResult(status -> {
                InstagramTrade trade = tradeRepository.findById(id)
                        .orElseThrow(() -> new IllegalArgumentException("Instagram trade not found"));
                Long signalId = trade.getSignal() == null ? null : trade.getSignal().getId();
                // The setup points at the signal, so it goes first; a refused signal rolls this back.
                tradeRepository.delete(trade);
                tradeRepository.flush();
                if (signalId != null && !tradeRepository.existsBySignalIdAndIdNot(signalId, id)) {
                    signalService.deleteUnused(signalId);
                }
            });
            return DeleteTradesResult.Item.ok(id, symbol);
        } catch (IllegalArgumentException e) {
            return DeleteTradesResult.Item.failed(id, symbol, e.getMessage());
        }
    }

    /**
     * Adds setups that have never been a signal and were charted in the last {@link #AUTO_ADD_MAX_AGE_DAYS}
     * days. Takes the newest setup per symbol and skips symbols that already have an active signal.
     */
    public AddToSignalsResult addRecentToSignals(LocalDate today) {
        LocalDate cutoff = today.minusDays(AUTO_ADD_MAX_AGE_DAYS);
        Set<String> activeSymbols = new HashSet<>();
        signalRepository.findByStatus(SignalStatus.ACTIVE).stream()
                .filter(s -> !s.isPersonal()) // a user's own recorded trade doesn't block a shared signal
                .forEach(s -> activeSymbols.add(s.getSymbol().toUpperCase(Locale.ROOT)));

        List<Long> ids = new ArrayList<>();
        tradeRepository.findBySignalIsNull().stream()
                .filter(t -> isOnOrAfter(setupDate(t), cutoff))
                .sorted(Comparator.comparing(InstagramTradeService::setupDate).reversed())
                .forEach(t -> {
                    if (activeSymbols.add(t.getSymbol().toUpperCase(Locale.ROOT))) ids.add(t.getId());
                });
        return addToSignals(ids);
    }

    /** The chart date, or else the post date; null when neither can be read. */
    static LocalDate setupDate(InstagramTrade t) {
        LocalDate chart = parseDate(t.getChartDate());
        if (chart != null) return chart;
        String post = t.getPostDateUtc();
        return post == null || post.length() < 10 ? null : parseDate(post.substring(0, 10));
    }

    private static LocalDate parseDate(String s) {
        if (s == null) return null;
        try {
            return LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static boolean isOnOrAfter(LocalDate date, LocalDate cutoff) {
        return date != null && !date.isBefore(cutoff);
    }

    private AddToSignalsResult.Item addOne(Long id) {
        try {
            return tx.execute(status -> {
                InstagramTrade trade = tradeRepository.findById(id)
                        .orElseThrow(() -> new IllegalArgumentException("Instagram trade not found"));
                if (trade.getSignal() != null && trade.getSignal().getStatus() == SignalStatus.ACTIVE) {
                    throw new IllegalArgumentException("already an active signal (#" + trade.getSignal().getId() + ")");
                }
                SignalResponse created = signalService.createFromSource(
                        InstagramSignalMapper.toCreateRequest(trade), SignalSource.INSTAGRAM,
                        InstagramSignalMapper.sourceRef(trade));
                trade.setSignal(signalRepository.getReferenceById(created.id()));
                tradeRepository.save(trade);
                return AddToSignalsResult.Item.ok(id, trade.getSymbol(), created.id());
            });
        } catch (IllegalArgumentException e) {
            String symbol = tradeRepository.findById(id).map(InstagramTrade::getSymbol).orElse(null);
            return AddToSignalsResult.Item.failed(id, symbol, e.getMessage());
        }
    }

    // --- import helpers ---

    private static void validateHeader(InstagramExportFile file) {
        if (!InstagramExportFile.FORMAT.equals(file.format())) {
            throw new IllegalArgumentException(
                    "Not a Breakout Desk export: use the Export JSON button in Breakout Desk.");
        }
        if (file.version() == null || file.version() != InstagramExportFile.SUPPORTED_VERSION) {
            throw new IllegalArgumentException("Unsupported export version " + file.version()
                    + " (this app reads version " + InstagramExportFile.SUPPORTED_VERSION + ").");
        }
    }

    /** Cleans one untrusted row; null when it cannot be identified. */
    static InstagramTrade normalize(InstagramExportTrade r) {
        String symbol = clip(cleanSymbol(r.symbol()), 50);
        String shortcode = clip(blankToNull(r.postShortcode()), 64);
        if (symbol == null || shortcode == null || r.imageIndex() == null || r.imageIndex() < 0) {
            return null;
        }
        String url = blankToNull(r.postUrl());
        return InstagramTrade.builder()
                .symbol(symbol)
                .timeframe(clip(blankToNull(r.timeframe()), 10))
                .chartDate(clip(blankToNull(r.chartDate()), 10))
                .direction(clip(blankToNull(r.direction()), 10))
                .entryLevel(price(r.entryLevel()))
                .stopLoss(price(r.stopLoss()))
                .stopLossNote(clip(blankToNull(r.stopLossNote()), 50))
                .targets(targets(r.targets()))
                .potentialMovePct(r.potentialMovePct() == null ? null : r.potentialMovePct().setScale(2, RoundingMode.HALF_UP))
                .notes(blankToNull(r.notes()))
                .postShortcode(shortcode)
                .postUrl(url != null && url.startsWith(INSTAGRAM_URL_PREFIX) ? clip(url, 255) : null)
                .postDateUtc(clip(blankToNull(r.postDateUtc()), 40))
                .imageIndex(r.imageIndex())
                .caption(blankToNull(r.caption()))
                .build();
    }

    private static String cleanSymbol(String raw) {
        String s = blankToNull(raw);
        if (s == null) return null;
        s = s.toUpperCase(Locale.ROOT);
        return s.startsWith("NSE:") ? blankToNull(s.substring(4)) : s;
    }

    private static BigDecimal price(BigDecimal v) {
        return v == null || v.signum() <= 0 ? null : v.setScale(2, RoundingMode.HALF_UP);
    }

    private static List<BigDecimal> targets(List<BigDecimal> raw) {
        if (raw == null) return List.of();
        return raw.stream().map(InstagramTradeService::price).filter(Objects::nonNull)
                .distinct().sorted().limit(MAX_TARGETS).toList();
    }

    private static String key(InstagramTrade t) {
        return t.getPostShortcode() + "#" + t.getImageIndex() + "#" + t.getSymbol();
    }

    private static boolean sameContent(InstagramTrade a, InstagramTrade b) {
        return Objects.equals(a.getTimeframe(), b.getTimeframe())
                && Objects.equals(a.getChartDate(), b.getChartDate())
                && Objects.equals(a.getDirection(), b.getDirection())
                && sameNumber(a.getEntryLevel(), b.getEntryLevel())
                && sameNumber(a.getStopLoss(), b.getStopLoss())
                && Objects.equals(a.getStopLossNote(), b.getStopLossNote())
                && sameTargets(a.getTargets(), b.getTargets())
                && sameNumber(a.getPotentialMovePct(), b.getPotentialMovePct())
                && Objects.equals(a.getNotes(), b.getNotes())
                && Objects.equals(a.getPostUrl(), b.getPostUrl())
                && Objects.equals(a.getPostDateUtc(), b.getPostDateUtc())
                && Objects.equals(a.getCaption(), b.getCaption());
    }

    private static boolean sameNumber(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private static boolean sameTargets(List<BigDecimal> a, List<BigDecimal> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (!sameNumber(a.get(i), b.get(i))) return false;
        }
        return true;
    }

    /** Overwrites the extracted fields; keeps id, key and the signal link. */
    private static void copyContent(InstagramTrade from, InstagramTrade to) {
        to.setTimeframe(from.getTimeframe());
        to.setChartDate(from.getChartDate());
        to.setDirection(from.getDirection());
        to.setEntryLevel(from.getEntryLevel());
        to.setStopLoss(from.getStopLoss());
        to.setStopLossNote(from.getStopLossNote());
        to.setTargets(from.getTargets());
        to.setPotentialMovePct(from.getPotentialMovePct());
        to.setNotes(from.getNotes());
        to.setPostUrl(from.getPostUrl());
        to.setPostDateUtc(from.getPostDateUtc());
        to.setCaption(from.getCaption());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String clip(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
