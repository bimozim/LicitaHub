package br.com.licitahub.business;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class CnpjValidatorTest {
    @Test void acceptsValidNumericAndAlphanumericCnpjAndNormalizesPresentation() {
        assertThat(CnpjValidator.isValid("04.252.011/0001-10")).isTrue();
        assertThat(CnpjValidator.normalize("12.ABC.345/01DE-35")).isEqualTo("12ABC34501DE35");
        assertThat(CnpjValidator.isValid("12.ABC.345/01DE-35")).isTrue();
    }

    @Test void rejectsRepeatedCharactersInvalidCheckDigitsAndMalformedSuffix() {
        assertThat(CnpjValidator.isValid("00.000.000/0000-00")).isFalse();
        assertThat(CnpjValidator.isValid("12.ABC.345/01DE-36")).isFalse();
        assertThat(CnpjValidator.isValid("12ABC34501DE3A")).isFalse();
    }
}
