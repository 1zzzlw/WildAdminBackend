package com.zzzlew.domain.blueprint;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.*;

public final class BlueprintChanges {
    private BlueprintChanges() {
    }

    public static JsonNode content(ObjectNode blueprint) {
        ObjectNode copy = blueprint.deepCopy();
        if (copy.get("editor") instanceof ObjectNode editor) {
            editor.remove("revision");
            if (editor.isEmpty()) {
                copy.remove("editor");
            }
        }
        if (copy.get("geometry") instanceof ObjectNode geometry && !geometry.has("components")) {
            geometry.putArray("components");
        }
        return copy;
    }

    public static Map<String, Object> describe(JsonNode before, JsonNode after) {
        List<Map<String, Object>> changes = new ArrayList<>();
        int total = 0;
        for (String bucket : List.of("elements", "components")) {
            Map<String, JsonNode> old = byId(before.path("geometry").path(bucket));
            Map<String, JsonNode> current = byId(after.path("geometry").path(bucket));
            SortedSet<String> ids = new TreeSet<>(old.keySet());
            ids.addAll(current.keySet());
            for (String id : ids) {
                JsonNode previous = old.get(id);
                JsonNode next = current.get(id);
                if (Objects.equals(previous, next)) {
                    continue;
                }
                total++;
                if (changes.size() == 100) {
                    continue;
                }
                SortedSet<String> keys = new TreeSet<>();
                if (previous != null) {
                    previous.fieldNames().forEachRemaining(keys::add);
                }
                if (next != null) {
                    next.fieldNames().forEachRemaining(keys::add);
                }
                List<String> fields = keys.stream().filter(key -> !Objects.equals(value(previous, key), value(next, key))).toList();
                String operation = previous == null ? "add" : next == null ? "remove" : "update";
                changes.add(Map.of("id", id, "bucket", bucket, "operation", operation, "fields", fields,
                        "before", brief(previous, fields), "after", brief(next, fields)));
            }
        }
        List<String> sections = List.of("meta", "geometry", "materials", "assets", "behaviors", "templates",
                        "instances", "placements", "editor").stream()
                .filter(name -> !Objects.equals(before.get(name), after.get(name))).toList();
        return Map.of("changed_entities", total, "entities", changes, "sections", sections,
                "truncated", total > changes.size());
    }

    private static Map<String, JsonNode> byId(JsonNode values) {
        Map<String, JsonNode> rows = new HashMap<>();
        if (values.isArray()) {
            for (JsonNode value : values) {
                if (value.path("id").isTextual()) {
                    rows.put(value.path("id").asText(), value);
                }
            }
        }
        return rows;
    }

    private static JsonNode value(JsonNode row, String key) {
        return row == null ? null : row.get(key);
    }

    private static Map<String, Object> brief(JsonNode row, List<String> fields) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String key : fields.stream().limit(24).toList()) {
            JsonNode value = value(row, key);
            if (value != null && value.isTextual() && value.asText().length() > 512) {
                result.put(key, value.asText().substring(0, 512) + "…");
            } else if (value != null && value.isContainerNode() && value.toString().length() > 2048) {
                result.put(key, Map.of("summary", "内容较大，仅记录字段变化"));
            } else {
                result.put(key, value);
            }
        }
        return result;
    }
}
