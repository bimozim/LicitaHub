package br.com.licitahub.web;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Converts role-projected response DTOs while omitting unavailable fields from the HTTP payload. */
@Component
public final class ApiJsonProjection {
    private final JsonMapper json;

    public ApiJsonProjection(JsonMapper json) {
        this.json = json;
    }

    public JsonNode omitNullFields(Object value) {
        JsonNode node = json.valueToTree(value);
        prune(node);
        return node;
    }

    private void prune(JsonNode node) {
        if (node instanceof ObjectNode object) {
            var omitted = object.properties().stream().filter(entry -> entry.getValue().isNull())
                    .map(java.util.Map.Entry::getKey).toList();
            object.remove(omitted);
            object.properties().forEach(entry -> prune(entry.getValue()));
        } else if (node instanceof ArrayNode array) {
            array.forEach(this::prune);
        }
    }
}
