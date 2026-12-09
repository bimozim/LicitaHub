package br.com.licitahub.documents;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class DocumentInspectionPolicyTest {
    @Test
    void developmentPolicyAllowsUninspectedFilesButNeverRejectedFiles() {
        var policy = new DocumentInspectionPolicy(false);

        assertThatCode(() -> policy.assertDownloadable("NOT_SCANNED")).doesNotThrowAnyException();
        assertThatThrownBy(() -> policy.assertDownloadable("REJECTED"))
                .isInstanceOf(ResponseStatusException.class)
                .hasFieldOrPropertyWithValue("statusCode", org.springframework.http.HttpStatus.GONE);
    }

    @Test
    void productionPolicyRequiresAnExplicitCleanResultAndFailsClosed() {
        var policy = new DocumentInspectionPolicy(true);

        assertThatCode(() -> policy.assertDownloadable("CLEAN")).doesNotThrowAnyException();
        for (String status : new String[] {"NOT_SCANNED", null}) {
            assertThatThrownBy(() -> policy.assertDownloadable(status))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasFieldOrPropertyWithValue("statusCode", org.springframework.http.HttpStatus.LOCKED);
        }
        assertThatThrownBy(() -> policy.assertDownloadable("REJECTED"))
                .isInstanceOf(ResponseStatusException.class)
                .hasFieldOrPropertyWithValue("statusCode", org.springframework.http.HttpStatus.GONE);
    }
}
