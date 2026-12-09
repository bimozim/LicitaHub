package br.com.licitahub.simulation;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static br.com.licitahub.simulation.Simulation.*;

class PricingTest {
    private static BigDecimal n(String value) { return new BigDecimal(value); }

    @Test
    void roundsLinesThenComputesTaxProfitBreakEvenAndTiedRanks() {
        var item = new Item("Lote A","Material",n("1.5"),n("8.55"),n("3.33"),n("6.67"));
        var details = new Details(Source.MANUAL,"Teste","Objeto","","",List.of(item),n("2"),n("10"),
                n("50"),List.of(new Competitor("A",n("10.01")),new Competitor("B",n("8"))));
        var result = Pricing.calculate(details);
        assertThat(result.estimatedValue()).isEqualByComparingTo("12.83");
        assertThat(result.base().revenue()).isEqualByComparingTo("10.01");
        assertThat(result.base().tax()).isEqualByComparingTo("1.00");
        assertThat(result.base().totalCost()).isEqualByComparingTo("8");
        assertThat(result.base().margin()).isEqualByComparingTo("20.08");
        assertThat(result.breakEven()).isEqualByComparingTo("7.78");
        assertThat(result.reduced().profit()).isEqualByComparingTo("-2.49");
        assertThat(result.ranking()).extracting(Pricing.Bid::rank).containsExactly(1,2,2);
        assertThat(result.reducedRanking().getFirst().own()).isTrue();
    }

    @Test
    void emptyDraftHasNoRevenueOrMargin() {
        var details = new Details(Source.MANUAL,"","","","",List.of(),n("7"),n("0"),
                n("100"),List.of());
        var result = Pricing.calculate(details);
        assertThat(result.base().profit()).isEqualByComparingTo("-7");
        assertThat(result.reduced().margin()).isNull();
    }
}
