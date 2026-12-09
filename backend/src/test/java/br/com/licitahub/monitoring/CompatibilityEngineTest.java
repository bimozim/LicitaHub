package br.com.licitahub.monitoring;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import static br.com.licitahub.monitoring.MonitoringModels.*;
import static org.assertj.core.api.Assertions.assertThat;

class CompatibilityEngineTest {
    private final CompatibilityEngine engine=new CompatibilityEngine();
    private final Weights weights=new Weights(50,15,10,10,10,5);

    @Test void normalizesAccentsAndReportsDeterministicReasonsAndScore() {
        var criteria=new Criteria(List.of("aquisição"),List.of("informática"),List.of("armamento"),List.of(),List.of(),
                List.of("MS"),List.of("Campo Grande"),List.of(6),List.of("Secretaria de Saúde"),
                new BigDecimal("100"),new BigDecimal("10000"),30);
        var p=new Procurement(java.util.UUID.randomUUID(),"82951245000169-1-000026/2026","26",6,"Pregão",
                "AQUISICAO de informática hospitalar", "Secretaria de Saude Municipal","Campo Grande","MS",
                new BigDecimal("500.00"),OffsetDateTime.now().plusDays(3),"https://pncp.gov.br/edital");
        var result=engine.evaluate(criteria,weights,p);
        assertThat(result.eliminated()).isFalse();
        assertThat(result.score()).isEqualTo(100);
        assertThat(result.reasons()).extracting(Reason::outcome).contains("MATCH");
    }

    @Test void appliesExclusionAndRequiredTermsAsEliminatoryCriteria() {
        var criteria=new Criteria(List.of("software"),List.of(),List.of("armamento"),List.of(),List.of(),
                List.of(),List.of(),List.of(),List.of(),null,null,null);
        var p=new Procurement(java.util.UUID.randomUUID(),"c","n",6,"Pregão","Compra de armamento",null,null,null,null,null,null);
        var result=engine.evaluate(criteria,weights,p);
        assertThat(result.eliminated()).isTrue();
        assertThat(result.reasons()).anySatisfy(reason -> assertThat(reason.outcome()).isEqualTo("ELIMINATED"));
    }

    @Test void distinguishesMissingDataFromFailedCriteria() {
        var criteria=new Criteria(List.of(),List.of(),List.of(),List.of("Tecnologia"),List.of("6201500"),
                List.of("MS"),List.of(),List.of(),List.of(),new BigDecimal("1000"),null,null);
        var p=new Procurement(java.util.UUID.randomUUID(),"c","n",null,null,"serviço",null,null,null,null,null,null);
        var result=engine.evaluate(criteria,weights,p);
        assertThat(result.eliminated()).isFalse();
        assertThat(result.reasons()).filteredOn(reason -> reason.outcome().equals("DATA_UNAVAILABLE"))
                .extracting(Reason::criterion).contains("Segmentos","CNAE","Localidade","Valor estimado");
    }

    @Test void desiredTermsContributeProportionallyToKeywordScore() {
        var criteria=new Criteria(List.of(),List.of("software","suporte","nuvem"),List.of(),List.of(),List.of(),
                List.of(),List.of(),List.of(),List.of(),null,null,null);
        var p=new Procurement(java.util.UUID.randomUUID(),"c","n",6,"Pregão","Serviço de software e suporte",null,null,null,null,null,null);
        var result=engine.evaluate(criteria,weights,p);
        assertThat(result.score()).isEqualTo(66);
        assertThat(result.reasons()).filteredOn(reason -> reason.criterion().equals("Termos desejáveis"))
                .singleElement().extracting(Reason::points).isEqualTo(33);
    }
}
