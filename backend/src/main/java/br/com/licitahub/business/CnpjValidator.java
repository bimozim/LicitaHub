package br.com.licitahub.business;

import java.util.Locale;

final class CnpjValidator {
    private CnpjValidator() { }

    static String normalize(String value) {
        if (value == null) return "";
        return value.strip().replaceAll("[./\\-\\s]", "").toUpperCase(Locale.ROOT);
    }

    static boolean isValid(String value) {
        String cnpj = normalize(value);
        if (!cnpj.matches("[A-Z0-9]{12}[0-9]{2}") || cnpj.chars().distinct().count() == 1) return false;
        return checkDigit(cnpj.substring(0, 12)) == cnpj.charAt(12) - '0'
                && checkDigit(cnpj.substring(0, 13)) == cnpj.charAt(13) - '0';
    }

    private static int checkDigit(String digits) {
        int sum = 0;
        int weight = 2;
        for (int index = digits.length() - 1; index >= 0; index--) {
            sum += (digits.charAt(index) - 48) * weight;
            weight = weight == 9 ? 2 : weight + 1;
        }
        int remainder = sum % 11;
        return remainder < 2 ? 0 : 11 - remainder;
    }
}
