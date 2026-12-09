package br.com.licitahub.proposals;

import static org.assertj.core.api.Assertions.assertThat;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import static br.com.licitahub.proposals.Proposal.*;

class ProposalPricingTest {
    private static BigDecimal n(String value){return new BigDecimal(value);}

    @Test void appliesDiscountPerItemAndRoundsLineTotalsHalfUp(){
        Item first=ProposalPricing.item(new ItemInput("Material","un",n("3"),n("2.10"),n("10.005"),n("10")));
        assertThat(first.total()).isEqualByComparingTo("27.01");
        assertThat(ProposalPricing.calculate(List.of(first),n("1.00"),n("2.00"),n("10.00")).revenue()).isEqualByComparingTo("27.01");
    }

    @Test void calculatesCostsTaxProfitMarginAndBreakEvenWithBigDecimal(){
        var item=ProposalPricing.item(new ItemInput("Serviço","hora",n("2.5"),n("4"),n("10"),n("0")));
        var result=ProposalPricing.calculate(List.of(item),n("3"),n("2"),n("10"));
        assertThat(result.revenue()).isEqualByComparingTo("25.00");
        assertThat(result.costs()).isEqualByComparingTo("15.00");
        assertThat(result.estimatedTaxes()).isEqualByComparingTo("2.50");
        assertThat(result.profit()).isEqualByComparingTo("7.50");
        assertThat(result.marginPercent()).isEqualByComparingTo("30.00");
        assertThat(result.breakEven()).isEqualByComparingTo("16.67");
    }

    @Test void negativeProfitIsPreservedAndNeverUsesFloatingPoint(){
        var item=ProposalPricing.item(new ItemInput("Item","un",n("1"),n("99.99"),n("1"),n("0")));
        assertThat(ProposalPricing.calculate(List.of(item),n("0"),n("0"),n("0")).profit()).isEqualByComparingTo("-98.99");
    }
}
