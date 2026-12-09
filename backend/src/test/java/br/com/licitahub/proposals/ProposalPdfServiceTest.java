package br.com.licitahub.proposals;

import static org.assertj.core.api.Assertions.assertThat;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import static br.com.licitahub.proposals.Proposal.*;

class ProposalPdfServiceTest {
    @Test void exportsCommercialTermsAndDoesNotLeakInternalCostsOrMargin(){
        View proposal=sample(List.of(new Item(UUID.randomUUID(),"Equipamento de exemplo","un",new BigDecimal("2"),new BigDecimal("1234.56"),new BigDecimal("125.00"),BigDecimal.ZERO,new BigDecimal("250.00"))));
        byte[] bytes=new ProposalPdfService().render(CommercialProposalPdf.from(proposal));
        String text;
        try(var document=Loader.loadPDF(bytes)){text=new PDFTextStripper().getText(document);}catch(Exception e){throw new AssertionError(e);}
        assertThat(text).contains("SIMULAÇÃO - documento","RASCUNHO - não enviada","Fornecedor exemplo","REF-01","Equipamento de exemplo","250,00","Entrega em 20 dias","Observação comercial");
        assertThat(text).doesNotContain("1.234,56","2.568,00","42,00%","944,20","SEGREDO_INTERNO","Custo unitário interno","Lucro");
    }

    @Test void repeatsCommercialTableHeaderAfterPageBreaks(){
        List<Item> items=IntStream.range(0,100).mapToObj(index->new Item(UUID.randomUUID(),"Item de teste "+index,"un",BigDecimal.ONE,
                new BigDecimal("10.00"),new BigDecimal("12.00"),BigDecimal.ZERO,new BigDecimal("12.00"))).toList();
        byte[] bytes=new ProposalPdfService().render(CommercialProposalPdf.from(sample(items)));
        try(var document=Loader.loadPDF(bytes)){
            String text=new PDFTextStripper().getText(document);
            assertThat(document.getNumberOfPages()).isGreaterThan(1);
            assertThat(text.split("ITENS DA PROPOSTA",-1)).hasSize(document.getNumberOfPages()+1);
        }catch(Exception e){throw new AssertionError(e);}
    }

    private static View sample(List<Item> items){
        return new View(new Summary(UUID.randomUUID(),18,"Fornecimento de equipamentos",Source.MANUAL,Status.DRAFT,true,false,
                LocalDate.of(2027,1,31),1,new BigDecimal("250.00"),OffsetDateTime.now(),OffsetDateTime.now()),UUID.randomUUID(),
                "Fornecedor exemplo",null,"responsavel@fixture.test","Órgão de teste","REF-01","Objeto ilustrativo",UUID.randomUUID(),
                LocalDate.now(),LocalDate.of(2027,1,31),"Entrega em 20 dias","Pagamento conforme edital","Garantia de 12 meses",
                "Observação comercial","SEGREDO_INTERNO_CUSTO_E_MARGEM",new BigDecimal("10"),new BigDecimal("99.99"),
                new BigDecimal("17.00"),new BigDecimal("42.00"),items,new FinancialSummary(new BigDecimal("250"),new BigDecimal("2568.00"),
                new BigDecimal("42.50"),new BigDecimal("-2360.50"),new BigDecimal("-944.20"),new BigDecimal("2672.73")),List.of());
    }
}
