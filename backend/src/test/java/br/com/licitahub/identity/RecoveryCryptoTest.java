package br.com.licitahub.identity;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RecoveryCryptoTest {
    private static final String TEST_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";

    @Test
    void codeIsExactlyFourDigitsAndPadsLeadingZeroes() {
        assertThat(RecoveryCrypto.formatCode(0)).isEqualTo("0000");
        assertThat(RecoveryCrypto.formatCode(7)).isEqualTo("0007");
        assertThat(RecoveryCrypto.formatCode(931)).isEqualTo("0931");
        assertThat(RecoveryCrypto.formatCode(9999)).isEqualTo("9999");
        assertThatThrownBy(() -> RecoveryCrypto.formatCode(10_000)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void hmacBindsCodeToChallengeAccountAndPurpose() {
        var crypto = new RecoveryCrypto(TEST_KEY);
        UUID challenge = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        byte[] digest = crypto.codeMac(challenge, user, "PASSWORD_RESET", "0042");

        assertThat(digest).hasSize(32);
        assertThat(crypto.matches(digest, crypto.codeMac(challenge, user, "PASSWORD_RESET", "0042"))).isTrue();
        assertThat(crypto.matches(digest, crypto.codeMac(challenge, UUID.randomUUID(), "PASSWORD_RESET", "0042"))).isFalse();
        assertThat(crypto.matches(digest, crypto.codeMac(challenge, user, "EMAIL_VERIFICATION", "0042"))).isFalse();
        assertThat(crypto.matches(digest, crypto.codeMac(challenge, user, "PASSWORD_RESET", "42"))).isFalse();
    }
}
