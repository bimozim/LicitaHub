package br.com.licitahub.agenda;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import static br.com.licitahub.agenda.WorkspaceAnalytics.*;
import static org.assertj.core.api.Assertions.assertThat;

class OpportunityCrmExportTest {
    @Test void pdfHasA4WorkspacePeriodAndPaginatedRowsWhileCsvEscapesFormulae() throws Exception {
        UUID user=UUID.randomUUID(),workspace=UUID.randomUUID();LocalDate from=LocalDate.of(2026,1,1),to=LocalDate.of(2026,1,31);
        List<OpportunityCrmRow> rows=IntStream.range(0,70).mapToObj(i->new OpportunityCrmRow(
                i==0?"=HYPERLINK(\"https://invalid.test\")":"Oportunidade de demonstração "+i,"IDENTIFIED","Órgão de teste",
                "MANUAL",new BigDecimal("1250.50"),"INTERNAL",new BigDecimal("1200.00"),null,from)).toList();
        OpportunityCrmMetrics metrics=new OpportunityCrmMetrics("Workspace de teste",false,from,to,true,70,0,
                new BigDecimal("87535.00"),0,0,0,0,0,BigDecimal.ZERO,List.of(),List.of(),List.of(),rows,List.of(),List.of(),OffsetDateTime.now());
        OpportunityCrmReport report=new OpportunityCrmReport("Workspace de teste",false,from,to,"BAR",List.of("SUMMARY","ACTIVE"),metrics);
        WorkspaceAnalyticsService service=new FixedAnalyticsService(report);
        WorkspaceAnalyticsController controller=new WorkspaceAnalyticsController(service,"America/Campo_Grande");
        var jwt=org.springframework.security.oauth2.jwt.Jwt.withTokenValue("synthetic").header("alg","RS256").subject(user.toString()).build();

        String csv=new String(controller.opportunityCsv(jwt,workspace,from,to,"BAR","SUMMARY,ACTIVE").getBody(),java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv).startsWith("\uFEFF").contains("Workspace de teste").contains("'=HYPERLINK");
        assertThat(csv).contains("Oportunidade de demonstração 69");

        byte[] bytes=controller.opportunityPdf(jwt,workspace,from,to,"BAR","SUMMARY,ACTIVE").getBody();
        try(var document=Loader.loadPDF(bytes)) {
            String text=new PDFTextStripper().getText(document);
            assertThat(document.getPage(0).getMediaBox().getWidth()).isEqualTo(595.27563f);
            assertThat(document.getPage(0).getMediaBox().getHeight()).isEqualTo(841.8898f);
            assertThat(document.getNumberOfPages()).isGreaterThan(1);
            assertThat(text).contains("Workspace: Workspace de teste","Período: 01/01/2026 a 31/01/2026","Oportunidade de demonstração 69","Página 2");
            assertThat(text).doesNotContain("1250,50","1200,00");
        }
    }

    private static final class FixedAnalyticsService extends WorkspaceAnalyticsService {
        private final OpportunityCrmReport report;
        FixedAnalyticsService(OpportunityCrmReport report){super(null,null,null,"America/Campo_Grande");this.report=report;}
        @Override OpportunityCrmReport opportunityCrmReport(UUID user,UUID workspace,LocalDate from,LocalDate to,
                String chartType,List<String> sections){return report;}
    }
}
