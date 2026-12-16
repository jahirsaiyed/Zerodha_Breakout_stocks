package com.trading.instagram;

import com.trading.signals.Signal;
import com.trading.signals.SignalRepository;
import com.trading.signals.SignalSource;
import com.trading.signals.SignalStatus;
import com.trading.signals.StopLossBasis;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Targets round-trip through the converter, and the list query loads the signal outside a session. */
@DataJpaTest
@TestPropertySource(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class InstagramTradeRepositoryTest {

    @Autowired private InstagramTradeRepository tradeRepository;
    @Autowired private SignalRepository signalRepository;

    private static InstagramTrade trade(String shortcode, String postDate) {
        return InstagramTrade.builder()
                .symbol("FORTIS").postShortcode(shortcode).imageIndex(0).postDateUtc(postDate)
                .entryLevel(new BigDecimal("839.00")).stopLoss(new BigDecimal("801.00"))
                .targets(List.of(new BigDecimal("900.00"), new BigDecimal("978.50")))
                .build();
    }

    @Test
    void findAllWithSignal_loadsTargetsAndSignalNewestFirst() {
        Signal signal = signalRepository.save(Signal.builder()
                .symbol("FORTIS").entryPrice(new BigDecimal("839")).stopLoss(new BigDecimal("801"))
                .target(new BigDecimal("978.5")).riskRewardRatio(new BigDecimal("3.6447"))
                .source(SignalSource.INSTAGRAM).status(SignalStatus.ACTIVE).closingBasis(StopLossBasis.DAILY)
                .build());
        InstagramTrade older = trade("OLD", "2026-11-01T04:00:00+00:00");
        older.setSignal(signal);
        tradeRepository.save(older);
        tradeRepository.save(trade("NEW", "2026-12-01T04:00:00+00:00"));

        List<InstagramTrade> all = tradeRepository.findAllWithSignal();

        assertThat(all).extracting(InstagramTrade::getPostShortcode).containsExactly("NEW", "OLD");
        assertThat(all.get(1).getTargets()).containsExactly(new BigDecimal("900.00"), new BigDecimal("978.50"));
        // Accessed after the repository's session closed: must have been fetch-joined.
        assertThat(all.get(1).getSignal().getStatus()).isEqualTo(SignalStatus.ACTIVE);
        assertThat(all.get(0).getSignal()).isNull();
    }

    @Test
    void findDistinctSymbols_listsEachSymbolOnce() {
        tradeRepository.save(trade("A", null));
        tradeRepository.save(trade("B", null));
        InstagramTrade tcs = trade("C", null);
        tcs.setSymbol("TCS");
        tradeRepository.save(tcs);

        assertThat(tradeRepository.findDistinctSymbols()).containsExactly("FORTIS", "TCS");
    }

    @Test
    void findBySignalIsNull_returnsOnlySetupsNeverAdded() {
        Signal signal = signalRepository.save(Signal.builder()
                .symbol("FORTIS").entryPrice(new BigDecimal("839")).stopLoss(new BigDecimal("801"))
                .target(new BigDecimal("978.5")).riskRewardRatio(new BigDecimal("3.6447"))
                .source(SignalSource.INSTAGRAM).status(SignalStatus.CANCELLED).closingBasis(StopLossBasis.DAILY)
                .build());
        InstagramTrade added = trade("ADDED", null);
        added.setSignal(signal);
        tradeRepository.save(added);
        tradeRepository.save(trade("FRESH", null));

        assertThat(tradeRepository.findBySignalIsNull()).extracting(InstagramTrade::getPostShortcode)
                .containsExactly("FRESH");
    }

    private Signal instagramSignal() {
        return signalRepository.save(Signal.builder()
                .symbol("FORTIS").entryPrice(new BigDecimal("839")).stopLoss(new BigDecimal("801"))
                .target(new BigDecimal("978.5")).riskRewardRatio(new BigDecimal("3.6447"))
                .source(SignalSource.INSTAGRAM).status(SignalStatus.ACTIVE).closingBasis(StopLossBasis.DAILY)
                .build());
    }

    @Test
    void existsBySignalIdAndIdNot_seesOnlyOtherSetupsOnTheSameSignal() {
        Signal signal = instagramSignal();
        InstagramTrade first = trade("A", null);
        first.setSignal(signal);
        first = tradeRepository.save(first);

        assertThat(tradeRepository.existsBySignalIdAndIdNot(signal.getId(), first.getId())).isFalse();

        InstagramTrade second = trade("B", null);
        second.setSignal(signal);
        tradeRepository.save(second);

        assertThat(tradeRepository.existsBySignalIdAndIdNot(signal.getId(), first.getId())).isTrue();
    }

    @Test
    void deletingTheSetupThenItsSignal_satisfiesTheForeignKey() {
        Signal signal = instagramSignal();
        InstagramTrade t = trade("A", null);
        t.setSignal(signal);
        t = tradeRepository.save(t);

        tradeRepository.delete(t);
        tradeRepository.flush();
        signalRepository.deleteById(signal.getId());

        assertThat(tradeRepository.findAll()).isEmpty();
        assertThat(signalRepository.findById(signal.getId())).isEmpty();
    }
}
