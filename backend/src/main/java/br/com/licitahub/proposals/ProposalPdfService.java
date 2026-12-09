package br.com.licitahub.proposals;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.stereotype.Service;
import static br.com.licitahub.proposals.Proposal.*;

/** Renders only the commercial projection; private cost and margin fields are never passed to this class. */
@Service
class ProposalPdfService {
    private static final NumberFormat BRL=NumberFormat.getCurrencyInstance(Locale.forLanguageTag("pt-BR"));
    byte[] render(CommercialProposalPdf proposal) {
        try(PDDocument pdf=new PDDocument();ByteArrayOutputStream bytes=new ByteArrayOutputStream()) {
            PageWriter writer=new PageWriter(pdf);
            writer.line("LICITAHUB · PROPOSTA COMERCIAL",15,true);
            if(proposal.simulated())writer.line("SIMULAÇÃO - documento para planejamento interno",11,true);
            if(proposal.draft())writer.line("RASCUNHO - não enviada",11,true);
            writer.line("Proposta nº "+proposal.number(),11,true);
            writer.line("Proponente: "+proposal.proponentName(),10,false);
            if(proposal.proponentTaxId()!=null&&!proposal.proponentTaxId().isBlank())writer.line("CNPJ: "+proposal.proponentTaxId(),10,false);
            writer.line("Órgão contratante: "+fallback(proposal.contractingAuthority()),10,false);
            writer.line("Referência: "+fallback(proposal.reference()),10,false);
            writer.wrapped("Objeto: "+proposal.object(),10,false);
            writer.line("Emissão: "+proposal.issuedOn()+"     Validade: "+(proposal.validUntil()==null?"Não informada":proposal.validUntil()),10,false);
            writer.line("",8,false);
            writer.tableHeader();
            for(CommercialProposalPdf.Line item:proposal.lines()) {
                List<String> lines=wrap(item.description(),36);
                for(int i=0;i<lines.size();i++) {
                    writer.ensure(34);
                    writer.row(i==0?lines.get(i):"  "+lines.get(i),i==0?item.unit():"",i==0?item.quantity().stripTrailingZeros().toPlainString():"",i==0?BRL.format(item.unitPrice()):"",i==0?BRL.format(item.total()):"");
                }
            }
            writer.endTable();
            writer.ensure(66);writer.line("Valor total comercial: "+BRL.format(proposal.total()),12,true);
            writer.wrapped("Condições de entrega: "+fallback(proposal.deliveryTerms()),10,false);
            writer.wrapped("Condições de pagamento: "+fallback(proposal.paymentTerms()),10,false);
            writer.wrapped("Garantias: "+fallback(proposal.guarantees()),10,false);
            writer.wrapped("Observações: "+fallback(proposal.notes()),10,false);
            writer.line("Responsável: "+fallback(proposal.responsibleName()),10,false);
            writer.line("Documento comercial interno. Não contém assinatura digital nem protocolo governamental.",8,false);
            writer.close();pdf.save(bytes);return bytes.toByteArray();
        } catch(IOException e){throw new IllegalStateException("PDF generation failed",e);}
    }
    private static String fallback(String text){return text==null||text.isBlank()?"-":text;}
    private static List<String> wrap(String value,int max){List<String> result=new ArrayList<>();StringBuilder line=new StringBuilder();for(String word:fallback(value).split("\\s+")){if(line.length()+word.length()+1>max&&!line.isEmpty()){result.add(line.toString());line.setLength(0);}if(!line.isEmpty())line.append(' ');line.append(word);}if(!line.isEmpty())result.add(line.toString());return result;}

    private static final class PageWriter {
        private final PDDocument document;private PDPageContentStream stream;private float y;private int pageNumber;private boolean inTable;
        private final PDType1Font regular=new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        private final PDType1Font bold=new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
        PageWriter(PDDocument document)throws IOException{this.document=document;newPage();}
        void ensure(float needed)throws IOException{if(y<needed){newPage();if(inTable)drawTableHeader();}}
        void line(String text,float size,boolean strong)throws IOException{ensure(size+8);stream.beginText();stream.setFont(strong?bold:regular,size);stream.newLineAtOffset(42,y);stream.showText(safe(text));stream.endText();y-=size+7;}
        void wrapped(String text,float size,boolean strong)throws IOException{for(String part:wrap(text,100))line(part,size,strong);}
        void tableHeader()throws IOException{ensure(54);inTable=true;drawTableHeader();}
        private void drawTableHeader()throws IOException{line("ITENS DA PROPOSTA",11,true);stream.moveTo(42,y);stream.lineTo(553,y);stream.stroke();y-=14;row("Descrição","Un.","Qtd.","Preço unitário","Total");stream.moveTo(42,y+8);stream.lineTo(553,y+8);stream.stroke();y-=7;}
        void endTable(){inTable=false;}
        void row(String description,String unit,String quantity,String price,String total)throws IOException{ensure(22);text(description,42,9);text(unit,328,9);text(quantity,365,9);text(price,405,9);text(total,482,9);y-=17;}
        private void text(String value,float x,float size)throws IOException{stream.beginText();stream.setFont(regular,size);stream.newLineAtOffset(x,y);stream.showText(safe(value));stream.endText();}
        private void newPage()throws IOException{if(stream!=null)stream.close();PDPage page=new PDPage(PDRectangle.A4);document.addPage(page);stream=new PDPageContentStream(document,page);y=PDRectangle.A4.getHeight()-48;pageNumber++;}
        void close()throws IOException{stream.beginText();stream.setFont(regular,8);stream.newLineAtOffset(500,24);stream.showText("Página "+pageNumber);stream.endText();stream.close();}
        private String safe(String text){return text.replace('—','-').replace('–','-').replaceAll("[^\\x20-\\xFF]","?");}
    }
}
