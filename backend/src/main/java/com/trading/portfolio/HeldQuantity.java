package com.trading.portfolio;

import com.trading.broker.BrokerAdapter;
import com.trading.broker.Holding;
import com.trading.signals.Position;
import com.trading.signals.PositionStatus;

/**
 * Shares of a position's symbol the account holds right now (holdings plus today's net delivery
 * quantity), less what the user's other ACTIVE positions in the same symbol account for. Used to never
 * sell, or place a target for, more shares than this position really has.
 */
final class HeldQuantity {

    private HeldQuantity() {}

    static int forPosition(BrokerAdapter broker, PortfolioDbService db, Position pos) {
        int held = broker.getHoldings().stream()
                .filter(h -> h.symbol().equals(pos.getSymbol()))
                .mapToInt(Holding::quantity)
                .sum();
        held += broker.getCncDayNetQuantities().getOrDefault(pos.getSymbol(), 0);
        int others = db.getPositionsByStatus(pos.getUser().getId(), PositionStatus.ACTIVE).stream()
                .filter(p -> p.getSymbol().equals(pos.getSymbol()) && !p.getId().equals(pos.getId()))
                .mapToInt(Position::getQuantity)
                .sum();
        return Math.max(0, held - others);
    }
}
