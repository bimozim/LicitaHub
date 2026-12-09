package br.com.licitahub.proposals;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

final class ProposalPricing {
    private ProposalPricing() { }
    static BigDecimal money(BigDecimal value) { return value.setScale(2, RoundingMode.HALF_UP); }
    static Proposal.Item item(Proposal.ItemInput input) {
        BigDecimal netUnit = input.unitPrice().multiply(BigDecimal.ONE.subtract(input.discountPercent().movePointLeft(2)));
        BigDecimal total = money(input.quantity().multiply(netUnit));
        return new Proposal.Item(null,input.description().strip(),input.unit().strip(),input.quantity(),input.unitCost(),input.unitPrice(),input.discountPercent(),total);
    }
    static Proposal.FinancialSummary calculate(List<Proposal.Item> items, BigDecimal freight,
            BigDecimal expenses, BigDecimal taxPercent) {
        BigDecimal revenue = items.stream().map(Proposal.Item::total).reduce(BigDecimal.ZERO,BigDecimal::add);
        BigDecimal itemCosts = items.stream().map(i -> i.quantity().multiply(i.unitCost())).reduce(BigDecimal.ZERO,BigDecimal::add);
        BigDecimal costs = money(itemCosts.add(freight).add(expenses));
        BigDecimal taxes = money(revenue.multiply(taxPercent.movePointLeft(2)));
        BigDecimal profit = money(revenue.subtract(costs).subtract(taxes));
        BigDecimal margin = revenue.signum()==0 ? BigDecimal.ZERO.setScale(2) : profit.movePointRight(2).divide(revenue,2,RoundingMode.HALF_UP);
        BigDecimal taxRate=taxPercent.movePointLeft(2);
        BigDecimal breakEven=taxRate.compareTo(BigDecimal.ONE)>=0?costs:money(costs.divide(BigDecimal.ONE.subtract(taxRate),2,RoundingMode.CEILING));
        return new Proposal.FinancialSummary(money(revenue),costs,taxes,profit,margin,breakEven);
    }
}
