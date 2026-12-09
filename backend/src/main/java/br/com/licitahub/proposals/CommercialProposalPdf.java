package br.com.licitahub.proposals;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import static br.com.licitahub.proposals.Proposal.*;

/** Explicit commercial-only projection. Internal costs, taxes, margin and profit are not representable here. */
record CommercialProposalPdf(long number, boolean simulated, boolean draft, String proponentName,
        String proponentTaxId, String contractingAuthority, String reference, String object,
        LocalDate issuedOn, LocalDate validUntil, List<Line> lines, BigDecimal total,
        String deliveryTerms, String paymentTerms, String guarantees, String notes,
        String responsibleName) {
    record Line(String description,String unit,BigDecimal quantity,BigDecimal unitPrice,BigDecimal total) { }
    static CommercialProposalPdf from(View view){return new CommercialProposalPdf(view.summary().number(),view.summary().simulated(),
            view.summary().status()==Status.DRAFT||view.summary().status()==Status.IN_PREPARATION,view.proponentName(),view.proponentTaxId(),
            view.contractingAuthority(),view.procurementReference(),view.objectDescription(),view.issuedOn(),view.validUntil(),
            view.items().stream().map(item->new Line(item.description(),item.unit(),item.quantity(),item.unitPrice(),item.total())).toList(),
            view.financials().revenue(),view.deliveryTerms(),view.paymentTerms(),view.guarantees(),view.notes(),view.responsibleName());}
}
