package br.com.licitahub.documents;

import br.com.licitahub.documents.DocumentModels.ScanStatus;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Fail-closed download gate for deployments that require a malware scanner. */
@Component
final class DocumentInspectionPolicy {
    private final boolean cleanScanRequired;

    DocumentInspectionPolicy(@Value("${licitahub.documents.require-clean-scan:false}") boolean cleanScanRequired) {
        this.cleanScanRequired = cleanScanRequired;
    }

    void assertDownloadable(String scanStatus) {
        if (ScanStatus.REJECTED.name().equals(scanStatus)) {
            throw new ResponseStatusException(HttpStatus.GONE);
        }
        if (cleanScanRequired && !ScanStatus.CLEAN.name().equals(scanStatus)) {
            throw new ResponseStatusException(HttpStatus.LOCKED, "Documento aguardando inspeção de segurança.");
        }
    }
}
