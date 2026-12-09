package br.com.licitahub.agenda;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import static br.com.licitahub.agenda.WorkspaceAnalytics.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/analytics")
class WorkspaceAnalyticsController {
    private final WorkspaceAnalyticsService service;
    private final ZoneId zone;
    WorkspaceAnalyticsController(WorkspaceAnalyticsService service,
            @Value("${licitahub.agenda.calendar-zone:${LICITAHUB_CALENDAR_ZONE:America/Campo_Grande}}") String zone) {
        this.service=service;this.zone=ZoneId.of(zone);
    }

    @GetMapping
    ResponseEntity<Dashboard> dashboard(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,
            @RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to) {
        LocalDate today=LocalDate.now(zone);
        return noStore(service.dashboard(user(jwt),workspace,from==null?today.minusDays(29):from,to==null?today:to));
    }

    @GetMapping("/reports/{type}")
    ResponseEntity<ReportPage> report(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable String type,
            @RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int pageSize) {
        LocalDate today=LocalDate.now(zone);
        return noStore(service.report(user(jwt),workspace,type,from==null?today.minusDays(29):from,to==null?today:to,page,pageSize));
    }

    @GetMapping("/opportunities")
    ResponseEntity<OpportunityCrmMetrics> opportunityCrm(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,
            @RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to) {
        LocalDate today=LocalDate.now(zone);
        return noStore(service.opportunityCrm(user(jwt),workspace,from==null?today.withDayOfMonth(1):from,to==null?today:to));
    }

    @GetMapping(value="/reports/opportunities/crm/export",params="format=csv",produces="text/csv;charset=UTF-8")
    ResponseEntity<byte[]> opportunityCsv(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,
            @RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,
            @RequestParam(defaultValue="LINE") String chartType,@RequestParam(required=false) String sections) {
        OpportunityCrmReport report=opportunityCrmReport(jwt,workspace,from,to,chartType,sections);
        byte[] content=renderOpportunityCsv(report);
        String filename="licitahub-oportunidades-%s-%s.csv".formatted(report.from(),report.to());
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).contentLength(content.length)
                .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(filename,StandardCharsets.UTF_8).build().toString())
                .header(HttpHeaders.CACHE_CONTROL,"private, no-store").body(content);
    }

    @GetMapping(value="/reports/opportunities/crm/export",params="format=pdf",produces=MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> opportunityPdf(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,
            @RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,
            @RequestParam(defaultValue="LINE") String chartType,@RequestParam(required=false) String sections) {
        OpportunityCrmReport report=opportunityCrmReport(jwt,workspace,from,to,chartType,sections);
        byte[] content=renderOpportunityPdf(report);
        String filename="licitahub-oportunidades-%s-%s.pdf".formatted(report.from(),report.to());
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).contentLength(content.length)
                .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(filename,StandardCharsets.UTF_8).build().toString())
                .header(HttpHeaders.CACHE_CONTROL,"private, no-store").header("X-Content-Type-Options","nosniff").body(content);
    }

    private OpportunityCrmReport opportunityCrmReport(Jwt jwt,UUID workspace,LocalDate from,LocalDate to,String chartType,String sections) {
        LocalDate today=LocalDate.now(zone);
        return service.opportunityCrmReport(user(jwt),workspace,from==null?today.withDayOfMonth(1):from,to==null?today:to,
                chartType,sections==null?List.of():List.of(sections.split(",")));
    }

    private byte[] renderOpportunityCsv(OpportunityCrmReport report) {
        OpportunityCrmMetrics m=report.metrics();StringBuilder output=new StringBuilder("\uFEFF");
        csvLine(output,"Seção","Indicador / registro","Etapa","Órgão contratante","Origem","Valor estimado (R$)","Valor pretendido (R$)","Prazo","Criada em");
        if(report.sections().contains("SUMMARY"))csvLine(output,"Resumo executivo","Workspace",report.workspaceName(),report.simulatedWorkspace()?"DEMONSTRAÇÃO":"REAL");
        if(report.sections().contains("PERFORMANCE")){
            csvLine(output,"Indicadores","Oportunidades ativas",Long.toString(m.active()));
            csvLine(output,"Indicadores","Oportunidades em proposta",Long.toString(m.proposal()));
            csvLine(output,"Indicadores","Oportunidades vencidas",Long.toString(m.won()));
            csvLine(output,"Indicadores","Oportunidades perdidas",Long.toString(m.lost()));
            csvLine(output,"Indicadores","Oportunidades simuladas",Long.toString(m.simulated()));
        }
        if(report.sections().contains("SUCCESS"))csvLine(output,"Taxa de sucesso","Vencidas ÷ (vencidas + perdidas)",m.successRate().toPlainString()+"%",
                "Período: "+m.from()+" a "+m.to()+"; somente oportunidades não simuladas cujo estado atual foi atualizado no período.");
        if(report.sections().contains("VALUES"))csvLine(output,"Valores","Valor estimado no funil ativo",m.activeEstimatedValue().toPlainString(),
                m.includesInternalEstimates()?"Estimativas oficiais e internas autorizadas":"Somente valores oficiais PNCP");
        if(report.sections().contains("FUNNEL"))for(OpportunityStageMetric row:m.funnel())csvLine(output,"Funil",row.stage(),Long.toString(row.count()),row.estimatedValue().toPlainString());
        if(report.sections().contains("EVOLUTION"))for(OpportunityTrendPoint row:m.evolution())csvLine(output,"Evolução",row.bucket(),Long.toString(row.created()),Long.toString(row.won()),Long.toString(row.lost()));
        if(report.sections().contains("AUTHORITIES"))for(OpportunityAuthorityMetric row:m.authorities())csvLine(output,"Órgãos",row.authority(),Long.toString(row.count()),row.estimatedValue().toPlainString());
        appendCrmRows(output,"Ativas",report.sections().contains("ACTIVE")?m.activeRows():List.of());
        appendCrmRows(output,"Vencidas e perdidas",report.sections().contains("CLOSED")?m.closedRows():List.of());
        appendCrmRows(output,"Prazos relevantes",report.sections().contains("DEADLINES")?m.deadlines():List.of());
        return output.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void appendCrmRows(StringBuilder out,String section,List<OpportunityCrmRow> rows) {
        for(OpportunityCrmRow row:rows)csvLine(out,section,row.title(),row.stage(),row.authority(),row.source(),
                row.estimatedValue()==null?"":row.estimatedValue().toPlainString(),row.proposedValue()==null?"":row.proposedValue().toPlainString(),
                row.deadline()==null?"":row.deadline().toString(),row.createdOn()==null?"":row.createdOn().toString());
    }
    private static void csvLine(StringBuilder out,String... values) {
        out.append(java.util.Arrays.stream(values).map(WorkspaceAnalyticsController::csv).collect(Collectors.joining(";"))).append("\r\n");
    }

    private byte[] renderOpportunityPdf(OpportunityCrmReport report) {
        try(PDDocument document=new PDDocument();ByteArrayOutputStream bytes=new ByteArrayOutputStream()) {
            new OpportunityPdfWriter(document,report,zone).write();document.save(bytes);return bytes.toByteArray();
        } catch(IOException failure){throw new IllegalStateException("Opportunity CRM PDF generation failed",failure);}
    }

    /** Compact A4 renderer shared with workspace analytics and protected by its existing workspace scope. */
    private static final class OpportunityPdfWriter {
        private static final float LEFT=40, RIGHT=555, WIDTH=515;
        private final PDDocument doc;private final OpportunityCrmReport report;private final OpportunityCrmMetrics metrics;private final ZoneId zone;
        private final PDType1Font regular=new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        private final PDType1Font bold=new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
        private PDPageContentStream stream;private float y;private int page=0;
        OpportunityPdfWriter(PDDocument doc,OpportunityCrmReport report,ZoneId zone){this.doc=doc;this.report=report;this.metrics=report.metrics();this.zone=zone;}
        void write()throws IOException {
            newPage();
            if(report.simulatedWorkspace())text("RELATÓRIO DE DEMONSTRAÇÃO — dados simulados",9,true,0x9a6700);
            if(report.sections().contains("SUMMARY")){
                section("Resumo executivo");text("Oportunidades ativas: "+metrics.active()+" · Em proposta: "+metrics.proposal(),10,false,0x334155);
                text("Vencidas: "+metrics.won()+" · Perdidas: "+metrics.lost()+" · Simuladas: "+metrics.simulated(),10,false,0x334155);
            }
            if(report.sections().contains("PERFORMANCE")){section("Indicadores de desempenho");table(List.of("Indicador","Resultado"),List.of(
                    List.of("Oportunidades ativas",Long.toString(metrics.active())),List.of("Em proposta",Long.toString(metrics.proposal())),
                    List.of("Vencidas",Long.toString(metrics.won())),List.of("Perdidas",Long.toString(metrics.lost()))));}
            if(report.sections().contains("SUCCESS")){section("Taxa de sucesso");text(br(metrics.successRate())+"% — vencidas ÷ (vencidas + perdidas)",10,false,0x334155);
                text("Considera estados atuais de oportunidades reais atualizados no período. Descartadas e simuladas não entram no denominador.",8,false,0x64748b);}
            if(report.sections().contains("VALUES")){section("Valores estimados");text("Valor estimado no funil ativo: "+currency(metrics.activeEstimatedValue()),12,true,0x1d4ed8);
                text(metrics.includesInternalEstimates()?"Inclui estimativas internas e oficiais permitidas para este perfil.":"Exibe somente estimativas oficiais do PNCP permitidas para este perfil.",8,false,0x64748b);}
            if(report.sections().contains("FUNNEL")){section("Distribuição por etapa");table(List.of("Etapa","Oportunidades","Valor estimado (R$)"),metrics.funnel().stream()
                    .map(r->List.of(stage(r.stage()),Long.toString(r.count()),currency(r.estimatedValue()))).toList());bars(metrics.funnel().stream().map(r->Map.entry(stage(r.stage()),r.count())).toList());}
            if(report.sections().contains("EVOLUTION")){section("Evolução de oportunidades — "+(report.chartType().equals("BAR")?"barras":"linhas"));trendChart(metrics.evolution(),report.chartType().equals("BAR"));
                table(List.of("Período","Criadas","Vencidas","Perdidas"),metrics.evolution().stream().map(r->List.of(r.bucket(),Long.toString(r.created()),Long.toString(r.won()),Long.toString(r.lost()))).toList());}
            if(report.sections().contains("AUTHORITIES")){section("Principais órgãos contratantes");table(List.of("Órgão","Oportunidades","Valor estimado (R$)"),metrics.authorities().stream()
                    .map(r->List.of(r.authority(),Long.toString(r.count()),currency(r.estimatedValue()))).toList());}
            if(report.sections().contains("ACTIVE"))opportunityTable("Oportunidades ativas",metrics.activeRows());
            if(report.sections().contains("CLOSED"))opportunityTable("Oportunidades vencidas e perdidas",metrics.closedRows());
            if(report.sections().contains("DEADLINES"))opportunityTable("Prazos relevantes",metrics.deadlines());
            closePage();
        }
        private void opportunityTable(String title,List<OpportunityCrmRow> rows)throws IOException{section(title);table(List.of("Oportunidade","Etapa","Órgão","Valor estimado","Prazo"),rows.stream().map(r->List.of(
                r.title(),stage(r.stage()),r.authority(),r.estimatedValue()==null?"—":currency(r.estimatedValue()),r.deadline()==null?"—":r.deadline().atZoneSameInstant(zone).format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")))).toList());}
        private void table(List<String> headers,List<List<String>> rows)throws IOException{
            if(rows.isEmpty()){text("Sem registros no período.",9,false,0x64748b);return;}
            float[] widths=new float[headers.size()];float total=0;for(int i=0;i<headers.size();i++){widths[i]=WIDTH/headers.size();total+=widths[i];}
            drawRow(headers,widths,true);for(List<String> row:rows){if(y<68){newPage();drawRow(headers,widths,true);}drawRow(row,widths,false);}
            y-=8;
        }
        private void drawRow(List<String> cells,float[] widths,boolean header)throws IOException{
            ensure(25);float x=LEFT;float rowHeight=header?24:22;
            fillColor(header?0x1d4e8a:0xf1f5f9);stream.addRect(LEFT,y-rowHeight,WIDTH,rowHeight);stream.fill();
            for(int i=0;i<cells.size();i++){String value=clip(cells.get(i),i==0?42:22);stream.beginText();stream.setFont(header?bold:regular,header?8:7.5f);fillColor(header?0xffffff:0x334560);stream.newLineAtOffset(x+5,y-15);stream.showText(safe(value));stream.endText();x+=widths[i];}
            y-=rowHeight;
        }
        private void bars(List<Map.Entry<String,Long>> values)throws IOException{
            if(values.isEmpty())return;ensure(34);long max=Math.max(1,values.stream().mapToLong(Map.Entry::getValue).max().orElse(1));
            for(Map.Entry<String,Long> value:values){ensure(16);text(clip(value.getKey(),22),7,false,0x475569);float x=175,w=(float)(300.0*value.getValue()/max);
                fillColor(0x60a5fa);stream.addRect(x,y-2,w,8);stream.fill();text(Long.toString(value.getValue()),7,true,0x334155);y-=14;}
        }
        private void trendChart(List<OpportunityTrendPoint> data,boolean bar)throws IOException{
            if(data.isEmpty()){text("Sem movimentações no período.",9,false,0x64748b);return;}ensure(155);
            float top=y;float left=LEFT+28,bottom=y-112,right=RIGHT;long max=Math.max(1,data.stream().mapToLong(p->Math.max(p.created(),Math.max(p.won(),p.lost()))).max().orElse(1));
            strokeColor(0xcbd5e1);stream.moveTo(left,bottom);stream.lineTo(right,bottom);stream.stroke();
            int n=data.size();float group=(right-left)/Math.max(1,n);int[] colors={0x2564eb,0x16a34a,0xdc2626};
            for(int s=0;s<3;s++){strokeColor(colors[s]);float previousX=0,previousY=0;
                for(int i=0;i<n;i++){OpportunityTrendPoint p=data.get(i);long count=s==0?p.created():s==1?p.won():p.lost();float x=left+group*(i+.5f),h=105f*count/max,py=bottom+h;
                    if(bar){fillColor(colors[s]);stream.addRect(x-group*.34f+s*group*.22f,bottom,group*.19f,h);stream.fill();}
                    else if(i>0){stream.moveTo(previousX,previousY);stream.lineTo(x,py);stream.stroke();}
                    previousX=x;previousY=py;
                }
            }
            text("Criadas: azul · Vencidas: verde · Perdidas: vermelho",7,false,0x64748b);y=Math.min(y,top-127);
        }
        private void section(String label)throws IOException{ensure(34);y-=5;text(label,12,true,0x1d4ed8);}
        private void text(String value,float size,boolean strong,int color)throws IOException{ensure(size+8);stream.beginText();stream.setFont(strong?bold:regular,size);fillColor(color);stream.newLineAtOffset(LEFT,y);stream.showText(safe(value));stream.endText();y-=size+5;}
        private void fillColor(int color)throws IOException{stream.setNonStrokingColor(((color>>16)&255)/255f,((color>>8)&255)/255f,(color&255)/255f);}
        private void strokeColor(int color)throws IOException{stream.setStrokingColor(((color>>16)&255)/255f,((color>>8)&255)/255f,(color&255)/255f);}
        private void newPage()throws IOException{if(stream!=null)closePage();doc.addPage(new PDPage(PDRectangle.A4));stream=new PDPageContentStream(doc,doc.getPage(doc.getNumberOfPages()-1));page++;y=PDRectangle.A4.getHeight()-42;
            text("LICITAHUB · CRM DE OPORTUNIDADES",15,true,0x1d4ed8);text("Workspace: "+report.workspaceName(),9,false,0x334155);
            text("Período: "+report.from().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))+" a "+report.to().format(DateTimeFormatter.ofPattern("dd/MM/yyyy")),9,false,0x334155);
            text("Emitido em: "+metrics.generatedAt().atZoneSameInstant(zone).format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))+" ("+zone+")",8,false,0x64748b);y-=8;}
        private void closePage()throws IOException{if(stream==null)return;stream.beginText();stream.setFont(regular,8);stream.newLineAtOffset(RIGHT-20,22);stream.showText("Página "+page);stream.endText();stream.close();stream=null;}
        private void ensure(float height)throws IOException{if(y<height){newPage();}}
        private String currency(java.math.BigDecimal value){return NumberFormat.getCurrencyInstance(Locale.forLanguageTag("pt-BR")).format(value.setScale(2,RoundingMode.HALF_UP));}
        private String br(java.math.BigDecimal value){return NumberFormat.getNumberInstance(Locale.forLanguageTag("pt-BR")).format(value.setScale(2,RoundingMode.HALF_UP));}
        private String clip(String value,int max){return value.length()>max?value.substring(0,max-1)+"…":value;}
        private String stage(String value){return switch(value){case "IDENTIFIED"->"Identificada";case "ANALYSIS"->"Em análise";case "PREPARATION"->"Em preparação";case "PROPOSAL_SENT"->"Proposta enviada";case "IN_DISPUTE"->"Em disputa";case "WAITING_RESULT"->"Aguardando resultado";case "WON"->"Vencida";case "LOST"->"Perdida";case "DISCARDED"->"Descartada";default->value;};}
        private String safe(String value){return value.replace('—','-').replace('·','|').replace('…','.').replaceAll("[^\\x20-\\xFF]","?");}
    }

    @GetMapping(value="/reports/{type}/export",params="format=csv",produces="text/csv;charset=UTF-8")
    ResponseEntity<byte[]> csv(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable String type,
            @RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to) {
        ReportPage report=export(jwt,workspace,type,from,to);byte[] content=renderCsv(report);
        String file="licitahub-"+type.toLowerCase(Locale.ROOT)+"-"+report.from()+"-"+report.to()+".csv";
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).contentLength(content.length)
                .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(file,StandardCharsets.UTF_8).build().toString())
                .header(HttpHeaders.CACHE_CONTROL,"private, no-store").body(content);
    }

    @GetMapping(value="/reports/{type}/export",params="format=pdf",produces=MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> pdf(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID workspace,@PathVariable String type,
            @RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to) {
        ReportPage report=export(jwt,workspace,type,from,to);byte[] bytes=render(report);
        String file="licitahub-"+type.toLowerCase(Locale.ROOT)+"-"+report.from()+"-"+report.to()+".pdf";
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).contentLength(bytes.length)
                .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(file,StandardCharsets.UTF_8).build().toString())
                .header(HttpHeaders.CACHE_CONTROL,"private, no-store").header("X-Content-Type-Options","nosniff").body(bytes);
    }

    private ReportPage export(Jwt jwt,UUID workspace,String type,LocalDate from,LocalDate to){LocalDate today=LocalDate.now(zone);return service.export(user(jwt),workspace,type,from==null?today.minusDays(29):from,to==null?today:to);}
    private UUID user(Jwt jwt){return UUID.fromString(jwt.getSubject());}
    private <T> ResponseEntity<T> noStore(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}

    static String csv(String value){
        String safe=value==null?"":value;String trimmed=safe.stripLeading();
        if(!trimmed.isEmpty()&&"=+-@".indexOf(trimmed.charAt(0))>=0)safe="'"+safe;
        return "\""+safe.replace("\"","\"\"").replace("\r"," ").replace("\n"," ")+"\"";
    }

    private static String reportLabel(String type){return switch(type){
        case "OPPORTUNITIES"->"Oportunidades";case "PROPOSALS"->"Propostas";case "CONTRACTS"->"Contratos";
        case "FINANCIAL"->"Execução financeira";case "DOCUMENTS"->"Documentos";case "AGENDA"->"Agenda";
        case "TASKS"->"Tarefas";case "PERFORMANCE"->"Desempenho comercial";default->type;};}

    static byte[] renderCsv(ReportPage report){
        StringBuilder csv=new StringBuilder("\uFEFF");List<String> headers=new ArrayList<>(List.of("Workspace","Período","Relatório","Modo"));headers.addAll(report.columns());
        csv.append(headers.stream().map(WorkspaceAnalyticsController::csv).collect(java.util.stream.Collectors.joining(";"))).append("\r\n");
        for(List<String> row:report.rows()){List<String> values=new ArrayList<>(List.of(report.workspaceName(),report.from()+" a "+report.to(),reportLabel(report.type()),report.simulated()?"SIMULADO":"REAL"));values.addAll(row);csv.append(values.stream().map(WorkspaceAnalyticsController::csv).collect(java.util.stream.Collectors.joining(";"))).append("\r\n");}
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    byte[] render(ReportPage report){
        try(PDDocument pdf=new PDDocument();ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
            PdfWriter writer=new PdfWriter(pdf,report,zone);
            for(int rowIndex=0;rowIndex<report.rows().size();rowIndex++)writer.record(rowIndex+1,report.columns(),report.rows().get(rowIndex));
            writer.close();pdf.save(bytes);return bytes.toByteArray();
        }catch(IOException ex){throw new IllegalStateException("Report PDF generation failed",ex);}
    }
    private static List<String> wrap(String text,int width){List<String> lines=new ArrayList<>();StringBuilder line=new StringBuilder();for(String word:text.split("\\s+")){if(line.length()+word.length()+1>width&&!line.isEmpty()){lines.add(line.toString());line.setLength(0);}if(!line.isEmpty())line.append(' ');line.append(word);}if(!line.isEmpty())lines.add(line.toString());return lines;}

    private static final class PdfWriter {
        private final PDDocument document;private final ReportPage report;private final ZoneId zone;private final PDType1Font regular=new PDType1Font(Standard14Fonts.FontName.HELVETICA);private final PDType1Font bold=new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);private PDPageContentStream stream;private float y;private int page;
        PdfWriter(PDDocument document,ReportPage report,ZoneId zone)throws IOException{this.document=document;this.report=report;this.zone=zone;newPage();}
        void ensure(float amount)throws IOException{if(y<amount)newPage();}
        void record(int number,List<String> columns,List<String> values)throws IOException{ensure(26);text("Registro "+number,10,true);for(int i=0;i<columns.size();i++)field(columns.get(i),i<values.size()?values.get(i):"");text("",4,false);}
        private void field(String label,String value)throws IOException{String formatted=value;if(label.contains("(R$)")||label.toLowerCase(Locale.ROOT).contains("valor registrado")){try{NumberFormat br=NumberFormat.getCurrencyInstance(Locale.forLanguageTag("pt-BR"));br.setMinimumFractionDigits(2);br.setMaximumFractionDigits(2);formatted=br.format(new BigDecimal(value).setScale(2,RoundingMode.HALF_UP));}catch(NumberFormatException ignored){}}
            for(String line:wrap(label+": "+formatted,96))text(line,8,false);}
        void text(String text,float size,boolean strong)throws IOException{ensure(size+12);stream.beginText();stream.setFont(strong?bold:regular,size);stream.newLineAtOffset(40,y);stream.showText(safe(text));stream.endText();y-=size+6;}
        private void newPage()throws IOException{if(stream!=null){stream.beginText();stream.setFont(regular,8);stream.newLineAtOffset(490,22);stream.showText("Página "+page);stream.endText();stream.close();}PDPage p=new PDPage(PDRectangle.A4);document.addPage(p);stream=new PDPageContentStream(document,p);y=PDRectangle.A4.getHeight()-42;page++;text("LICITAHUB · RELATÓRIO "+reportLabel(report.type()),14,true);text("Workspace: "+report.workspaceName(),9,false);text("Período: "+report.from()+" a "+report.to(),9,false);text("Gerado em: "+report.generatedAt().atZoneSameInstant(zone).toLocalDateTime()+" ("+zone+") · "+report.total()+" registros",8,false);if(report.simulated())text("DADOS SIMULADOS — ambiente de demonstração",9,true);text("Registro / campo / conteúdo",8,true);}
        void close()throws IOException{stream.beginText();stream.setFont(regular,8);stream.newLineAtOffset(490,22);stream.showText("Página "+page);stream.endText();stream.close();}
        private String safe(String text){return text.replace('—','-').replace('·','|').replace('–','-').replaceAll("[^\\x20-\\xFF]","?");}
    }
}
