package com.zzzlew.domain.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import com.zzzlew.exception.BusinessException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Component
public class ItemAssetValidator {
    public static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_PARTS = 512;
    private final Schema standard;
    private final Schema compact;

    public ItemAssetValidator(ObjectMapper mapper) throws IOException {
        try (var stream = new ClassPathResource("item_catalog/schema.json").getInputStream()) {
            ObjectNode definition = (ObjectNode) mapper.readTree(stream);
            ObjectNode strict = definition.deepCopy();
            ObjectNode geometry = (ObjectNode) strict.at("/properties/geometry");
            geometry.put("additionalProperties", false);
            ObjectNode instance = (ObjectNode) strict.at("/$defs/instanceRef");
            instance.put("additionalProperties", false);
            ObjectNode template = (ObjectNode) strict.at("/properties/geometry/properties/templates");
            var alternatives = template.putObject("additionalProperties").putArray("oneOf");
            alternatives.add(((ObjectNode) strict.at("/$defs/primitive")).deepCopy().put("additionalProperties", false));
            alternatives.addObject().put("$ref", "#/$defs/solid");
            standard = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(definition);
            compact = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(strict);
        }
    }

    public ObjectNode validate(JsonNode value) {
        if (!(value instanceof ObjectNode blueprint)) {
            throw invalid(List.of("顶层不是 JSON 对象"));
        }
        List<String> errors = new ArrayList<>();
        JsonNode meta = blueprint.path("meta");
        JsonNode geometry = blueprint.path("geometry");
        JsonNode elements = geometry.path("elements");
        JsonNode instances = geometry.path("instances");
        JsonNode templates = geometry.path("templates");
        JsonNode materials = blueprint.path("materials");
        JsonNode assets = blueprint.path("assets");
        if (!"asset".equals(meta.path("type").asText())) {
            errors.add("meta.type 必须为 asset");
        }
        if (meta.has("tags") && !meta.path("tags").isArray()) {
            errors.add("meta.tags 必须是数组");
        }
        if (!geometry.isObject() || !elements.isArray() || (!instances.isMissingNode() && !instances.isArray())
                || (!templates.isMissingNode() && !templates.isObject())) {
            errors.add("geometry.elements / instances 必须是数组，templates 必须是对象");
            throw invalid(errors);
        }
        if (elements.isEmpty() && instances.isEmpty()) {
            errors.add("物品必须包含零件");
        }
        if (elements.size() + instances.size() > MAX_PARTS || templates.size() > MAX_PARTS) {
            errors.add("物品零件或模板超过上限 " + MAX_PARTS);
        }
        if (!geometry.path("components").isEmpty() || !geometry.path("placements").isEmpty()) {
            errors.add("请将 components / placements 展开为 primitive / solid");
        }
        if (!blueprint.path("behaviors").isEmpty() || !blueprint.path("materialLibraries").isEmpty()) {
            errors.add("物品导入仅支持纯几何与 blueprint 内材质");
        }
        if ((!materials.isMissingNode() && !materials.isNull() && !materials.isObject())
                || (!assets.isMissingNode() && !assets.isNull() && !assets.isObject())) {
            errors.add("materials 和 assets 必须是对象");
        }
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        checkGeometrySize(elements, instances, templates);
        var problems = (instances.isEmpty() && templates.isEmpty() ? standard : compact).validate(blueprint);
        if (!problems.isEmpty()) {
            throw invalid(problems.stream().limit(20).map(problem -> {
                String message = problem.getMessage();
                return message.substring(0, Math.min(300, message.length()));
            }).toList());
        }
        Set<String> ids = new HashSet<>();
        Set<String> templateIds = new HashSet<>();
        for (JsonNode element : elements) {
            checkPart(element, materials, ids, errors);
        }
        for (JsonNode element : elements) {
            if ("boolean".equals(element.path("kind").asText())) {
                for (JsonNode operand : element.path("operands")) {
                    if (!ids.contains(operand.asText())) {
                        errors.add("布尔操作引用不存在的显式零件 " + operand.asText());
                    }
                }
            }
        }
        templates.fields().forEachRemaining(entry -> {
            JsonNode template = entry.getValue();
            checkPart(template, materials, templateIds, errors);
            if (entry.getKey().isBlank() || "boolean".equals(template.path("kind").asText())
                    || !identity(template.path("position"), 0) || !identity(template.path("rotation"), 0)
                    || !identity(template.path("scale"), 1)) {
                errors.add("模板名称、类型或变换无效：" + entry.getKey());
            }
        });
        for (JsonNode instance : instances) {
            checkId(instance, ids, errors);
            JsonNode template = templates.get(instance.path("ref").asText());
            if (template == null) {
                errors.add("实例引用不存在的模板 " + instance.path("ref").asText());
                continue;
            }
            for (JsonNode axis : instance.path("scale")) {
                if (!(axis.doubleValue() > 0)) {
                    errors.add("实例各轴缩放必须大于 0");
                }
            }
            instance.path("materialOverride").fields().forEachRemaining(entry -> {
                if (!entry.getKey().equals(template.path("material").asText()) || !materials.has(entry.getValue().asText())) {
                    errors.add("实例只能覆盖模板主材质，且目标材质必须已声明");
                }
            });
        }
        materials.fields().forEachRemaining(entry -> {
            JsonNode texture = entry.getValue().path("textureSet");
            if (texture.isTextual() && !assets.has(texture.asText())) {
                errors.add("材质 " + entry.getKey() + " 引用未声明的纹理");
            }
        });
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        return blueprint;
    }

    private static void checkGeometrySize(JsonNode elements, JsonNode instances, JsonNode templates) {
        Map<String, Integer> sizes = new HashMap<>();
        templates.fields().forEachRemaining(entry -> sizes.put(entry.getKey(), bytes(entry.getValue())));
        long size = (long) bytes(elements) + bytes(instances);
        for (JsonNode instance : instances) {
            size += sizes.getOrDefault(instance.path("ref").asText(), 0);
            if (size > MAX_BYTES) {
                throw invalid(List.of("物品按引用展开后的几何数据超过 4 MiB"));
            }
        }
        if (size > MAX_BYTES) {
            throw invalid(List.of("物品按引用展开后的几何数据超过 4 MiB"));
        }
    }

    private static int bytes(JsonNode value) {
        return value.toString().getBytes(StandardCharsets.UTF_8).length;
    }

    private static boolean identity(JsonNode value, int axis) {
        if (value.isMissingNode()) {
            return true;
        }
        return value.isArray() && value.size() == 3 && value.get(0).asDouble() == axis
                && value.get(1).asDouble() == axis && value.get(2).asDouble() == axis;
    }

    private static void checkPart(JsonNode part, JsonNode materials, Set<String> ids, List<String> errors) {
        checkId(part, ids, errors);
        if (!Set.of("primitive", "solid").contains(part.path("type").asText())) {
            errors.add("物品零件只允许 primitive / solid");
        }
        part.fields().forEachRemaining(field -> {
            if ((field.getKey().equals("material") || field.getKey().endsWith("Material"))
                    && field.getValue().isTextual() && !materials.has(field.getValue().asText())) {
                errors.add("零件引用未声明材质 " + field.getValue().asText());
            }
        });
    }

    private static void checkId(JsonNode part, Set<String> ids, List<String> errors) {
        String id = part.path("id").asText();
        if (id.isBlank() || !ids.add(id)) {
            errors.add("零件标识为空或重复：" + id);
        }
    }

    private static BusinessException invalid(List<String> errors) {
        return new BusinessException(422, Map.of("message", "物品校验失败，未写入目录",
                "issues", errors.stream().limit(20).toList()));
    }
}
