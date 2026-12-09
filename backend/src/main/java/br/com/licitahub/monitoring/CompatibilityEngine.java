package br.com.licitahub.monitoring;

import java.text.Normalizer;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import static br.com.licitahub.monitoring.MonitoringModels.*;

/** Deterministic catalog-to-profile scoring. A score describes textual/data fit only. */
final class CompatibilityEngine {
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    record Evaluation(int score, boolean eliminated, boolean comparable, List<Reason> reasons) { }

    Evaluation evaluate(Criteria criteria, Weights weights, Procurement procurement) {
        List<Reason> reasons = new ArrayList<>();
        boolean eliminated = false;
        int matched = 0, applicable = 0;

        List<String> required = safe(criteria.requiredKeywords());
        List<String> desired = safe(criteria.desiredKeywords());
        List<String> excluded = safe(criteria.excludedKeywords());
        if (!required.isEmpty() || !desired.isEmpty() || !excluded.isEmpty()) {
            String text = norm(procurement.object());
            boolean requiredMatch = required.stream().allMatch(word -> text.contains(norm(word)));
            boolean excludedMatch = excluded.stream().anyMatch(word -> text.contains(norm(word)));
            int keywordPoints = 0;
            if (!desired.isEmpty()) {
                long found = desired.stream().filter(word -> text.contains(norm(word))).count();
                keywordPoints = weights.keywords() == 0 ? 0 : (int)Math.round((double)weights.keywords() * found / desired.size());
                reasons.add(new Reason("Termos desejáveis", found > 0 ? "MATCH" : "NO_MATCH",
                        found + " de " + desired.size() + " termos encontrados.", keywordPoints));
            } else if (requiredMatch && !required.isEmpty()) keywordPoints = weights.keywords();
            reasons.add(new Reason("Palavras-chave", excludedMatch ? "ELIMINATED" : requiredMatch ? "MATCH" : "NO_MATCH",
                    excludedMatch ? "O objeto contém uma palavra excluída." : requiredMatch
                            ? "Todos os termos obrigatórios foram encontrados." : "Nem todos os termos obrigatórios foram encontrados.", keywordPoints));
            eliminated |= excludedMatch || !requiredMatch;
            if (weights.keywords() > 0 && (!required.isEmpty() || !desired.isEmpty())) {
                applicable += weights.keywords();
                if (requiredMatch) matched += keywordPoints;
            }
        }

        List<String> states = safe(criteria.states());
        List<String> cities = safe(criteria.municipalities());
        if (!states.isEmpty() || !cities.isEmpty()) {
            if (weights.location() > 0) applicable += weights.location();
            if (procurement.uf() == null && procurement.municipality() == null) {
                reasons.add(new Reason("Localidade", "DATA_UNAVAILABLE", "UF e município não estão disponíveis no registro.", 0));
            } else {
                boolean stateOk = states.isEmpty() || states.stream().anyMatch(s -> norm(s).equals(norm(procurement.uf())));
                boolean cityOk = cities.isEmpty() || cities.stream().anyMatch(s -> norm(s).equals(norm(procurement.municipality())));
                boolean ok = stateOk && cityOk;
                reasons.add(new Reason("Localidade", ok ? "MATCH" : "NO_MATCH", ok ? "A localidade corresponde ao perfil." : "A localidade não corresponde ao perfil.", ok ? weights.location() : 0));
                eliminated |= !ok;
                if (weights.location() > 0 && ok) matched += weights.location();
            }
        }

        if (!safe(criteria.modalities()).isEmpty()) {
            boolean ok = procurement.modalityId() != null && criteria.modalities().contains(procurement.modalityId());
            reasons.add(new Reason("Modalidade", procurement.modalityId() == null ? "DATA_UNAVAILABLE" : ok ? "MATCH" : "NO_MATCH",
                    procurement.modalityId() == null ? "Modalidade não informada pelo catálogo." : ok ? "Modalidade selecionada no perfil." : "Modalidade fora do perfil.", ok ? weights.modality() : 0));
            eliminated |= procurement.modalityId() != null && !ok;
            if (weights.modality() > 0) { applicable += weights.modality(); if (ok) matched += weights.modality(); }
        }

        List<String> agencies = safe(criteria.agencies());
        if (!agencies.isEmpty()) {
            if (weights.agency() > 0) applicable += weights.agency();
            if (procurement.organization() == null) reasons.add(new Reason("Órgão", "DATA_UNAVAILABLE", "Órgão não disponível no registro.", 0));
            else {
                boolean ok = agencies.stream().anyMatch(a -> norm(procurement.organization()).contains(norm(a)));
                reasons.add(new Reason("Órgão", ok ? "MATCH" : "NO_MATCH", ok ? "Órgão correspondente encontrado." : "Órgão fora dos critérios.", ok ? weights.agency() : 0));
                eliminated |= !ok;
                if (weights.agency() > 0 && ok) matched += weights.agency();
            }
        }

        if (criteria.minimumValue() != null || criteria.maximumValue() != null) {
            if (weights.value() > 0) applicable += weights.value();
            if (procurement.estimatedTotal() == null) reasons.add(new Reason("Valor estimado", "DATA_UNAVAILABLE", "O valor estimado não foi informado pelo PNCP.", 0));
            else {
                boolean ok = (criteria.minimumValue() == null || procurement.estimatedTotal().compareTo(criteria.minimumValue()) >= 0)
                        && (criteria.maximumValue() == null || procurement.estimatedTotal().compareTo(criteria.maximumValue()) <= 0);
                reasons.add(new Reason("Valor estimado", ok ? "MATCH" : "NO_MATCH", ok ? "Valor dentro da faixa escolhida." : "Valor fora da faixa escolhida.", ok ? weights.value() : 0));
                eliminated |= !ok;
                if (weights.value() > 0 && ok) matched += weights.value();
            }
        }

        if (criteria.deadlineWithinDays() != null) {
            if (weights.deadline() > 0) applicable += weights.deadline();
            OffsetDateTime deadline = procurement.proposalCloseAt();
            if (deadline == null) reasons.add(new Reason("Prazo", "DATA_UNAVAILABLE", "Prazo de proposta ausente no catálogo.", 0));
            else {
                boolean ok = !deadline.isBefore(OffsetDateTime.now()) && !deadline.isAfter(OffsetDateTime.now().plusDays(criteria.deadlineWithinDays()));
                reasons.add(new Reason("Prazo", ok ? "MATCH" : "NO_MATCH", ok ? "Prazo dentro do período configurado." : "Prazo fora do período configurado.", ok ? weights.deadline() : 0));
                if (weights.deadline() > 0 && ok) matched += weights.deadline();
            }
        }

        if (!safe(criteria.segments()).isEmpty()) reasons.add(new Reason("Segmentos", "DATA_UNAVAILABLE", "O catálogo PNCP consultado não fornece segmento empresarial comparável.", 0));
        if (!safe(criteria.cnaes()).isEmpty()) reasons.add(new Reason("CNAE", "DATA_UNAVAILABLE", "O registro público não contém CNAE do fornecedor para comparação.", 0));
        int score = applicable == 0 ? 0 : Math.max(0, Math.min(100, (int)Math.round(100.0 * matched / applicable)));
        return new Evaluation(score, eliminated, applicable > 0, List.copyOf(reasons));
    }

    static String norm(String value) {
        if (value == null) return "";
        return MARKS.matcher(Normalizer.normalize(value.strip().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)).replaceAll("");
    }

    private static <T> List<T> safe(List<T> values) { return values == null ? List.of() : values; }
}
