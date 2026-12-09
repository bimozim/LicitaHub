package br.com.licitahub.simulation;

import java.math.BigDecimal;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class Pricing {
    record Scenario(@JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal revenue, @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal tax, @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal totalCost, @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal profit, @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal margin) {}
    record Bid(String name, boolean own, @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal price, int rank) {}
    record Result(@JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal estimatedValue, @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal breakEven, Scenario base, Scenario reduced,
                  List<Bid> ranking, List<Bid> reducedRanking) {}

    static Result calculate(Simulation.Details data) {
        BigDecimal estimated = money(BigDecimal.ZERO);
        BigDecimal revenue = estimated;
        BigDecimal fixed = money(data.expenses());
        for (var item : data.items()) {
            estimated = estimated.add(money(item.quantity().multiply(item.estimate())));
            revenue = revenue.add(money(item.quantity().multiply(item.offer())));
            fixed = fixed.add(money(item.quantity().multiply(item.unitCost())));
        }
        var taxRate = data.taxPercent().movePointLeft(2);
        var reduced = money(revenue.multiply(BigDecimal.ONE.subtract(data.discountPercent().movePointLeft(2))));
        var breakEven = fixed.divide(BigDecimal.ONE.subtract(taxRate), 2, RoundingMode.CEILING);
        return new Result(estimated, breakEven, scenario(revenue,fixed,taxRate), scenario(reduced,fixed,taxRate),
                rank(revenue,data.competitors()), rank(reduced,data.competitors()));
    }

    private static Scenario scenario(BigDecimal revenue, BigDecimal fixed, BigDecimal rate) {
        var tax = money(revenue.multiply(rate));
        var cost = fixed.add(tax);
        var profit = revenue.subtract(cost);
        var margin = revenue.signum() == 0 ? null : profit.movePointRight(2).divide(revenue,2,RoundingMode.HALF_UP);
        return new Scenario(revenue,tax,cost,profit,margin);
    }

    private static List<Bid> rank(BigDecimal ownPrice, List<Simulation.Competitor> others) {
        var bids = new ArrayList<Bid>();
        bids.add(new Bid("Sua proposta", true, ownPrice, 0));
        others.forEach(b -> bids.add(new Bid(b.name(), false, money(b.price()), 0)));
        bids.sort(Comparator.comparing(Bid::price));
        var ranked = new ArrayList<Bid>();
        BigDecimal previous = null;
        int rank = 0;
        for (var bid : bids) {
            if (previous == null || previous.compareTo(bid.price()) != 0) rank = ranked.size() + 1;
            ranked.add(new Bid(bid.name(), bid.own(), bid.price(), rank));
            previous = bid.price();
        }
        return ranked;
    }

    private static BigDecimal money(BigDecimal value) { return value.setScale(2,RoundingMode.HALF_UP); }
}
