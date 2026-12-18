package com.zzzlew.server.impl;

import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zzzlew.domain.catalog.ItemAssetValidator;
import com.zzzlew.domain.catalog.ItemBounds;
import com.zzzlew.domain.entity.ItemCatalogItem;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.mapper.ItemCatalogMapper;
import com.zzzlew.server.ItemCatalogService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class ItemCatalogServiceImpl extends ServiceImpl<ItemCatalogMapper, ItemCatalogItem>
        implements ItemCatalogService {
    private final ItemAssetValidator validator;
    private final ObjectMapper json;

    @Override
    public Map<String, Object> listItems() throws IOException {
        List<ItemCatalogItem> rows = lambdaQuery()
                .select(ItemCatalogItem::getSource, ItemCatalogItem::getEntryJson)
                .orderByAsc(ItemCatalogItem::getId)
                .list();
        List<ObjectNode> entries = new ArrayList<>(rows.size());
        Map<String, Integer> categories = new LinkedHashMap<>();
        for (ItemCatalogItem row : rows) {
            ObjectNode entry = (ObjectNode) json.readTree(row.getEntryJson());
            entry.put("source", row.getSource());
            entries.add(entry);
            String category = entry.path("category").asText("");
            categories.merge(category.isEmpty() ? "other" : category, 1, Integer::sum);
        }
        return Map.of("count", entries.size(), "categories", categories, "items", entries);
    }

    @Override
    public JsonNode get(String id) throws IOException {
        validateId(id);
        ItemCatalogItem item = getById(id);
        if (item == null) {
            throw new BusinessException(404, "没有物品 " + id);
        }
        return json.readTree(item.getBlueprintJson());
    }

    @Override
    public Map<String, Object> importItem(String filename, byte[] data) throws IOException {
        if (filename == null || !filename.toLowerCase(Locale.ROOT).endsWith(".wild")) {
            throw new BusinessException(422, "请选择 .wild 物品文件");
        }
        if (data.length > ItemAssetValidator.MAX_BYTES) {
            throw new BusinessException(413, "文件超过 4 MB");
        }
        JsonNode value;
        try {
            value = json.readerFor(JsonNode.class).with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readValue(data);
        } catch (JsonProcessingException error) {
            throw new BusinessException(422, "不是合法 JSON：" + error.getOriginalMessage());
        }
        ObjectNode blueprint = validator.validate(value);
        JsonNode meta = blueprint.path("meta");
        String name = meta.path("name").asText().strip();
        if (name.isEmpty()) {
            String basename = filename.replace('\\', '/');
            name = basename.substring(basename.lastIndexOf('/') + 1, basename.length() - 5);
        }
        String requested = meta.path("id").asText().strip().toLowerCase(Locale.ROOT);
        ObjectNode entry = store(blueprint, name, requested);
        return Map.of("item", entry, "ok", true);
    }

    @Override
    public Map<String, Object> delete(String id) {
        validateId(id);
        if (!lambdaUpdate().eq(ItemCatalogItem::getId, id)
                .eq(ItemCatalogItem::getSource, ItemCatalogItem.IMPORTED).remove()) {
            throw new BusinessException(404, "只能删除用户导入的物品");
        }
        return Map.of("ok", true, "id", id);
    }

    private ObjectNode store(ObjectNode blueprint, String name, String requested) throws JsonProcessingException {
        JsonNode meta = blueprint.path("meta");
        JsonNode geometry = blueprint.path("geometry");
        String category = meta.path("category").asText("");
        ObjectNode entry = json.createObjectNode().put("name", name)
                .put("category", category.isEmpty() ? ItemCatalogItem.IMPORTED : category)
                .put("parts", geometry.path("elements").size() + geometry.path("instances").size())
                .put("needsReview", false);
        ArrayNode tags = entry.putArray("tags");
        for (JsonNode tag : meta.path("tags")) {
            if (tags.size() == 12) {
                break;
            }
            tags.add(tag.isValueNode() ? tag.asText() : json.writeValueAsString(tag));
        }
        ArrayNode footprint = entry.putArray("footprint");
        for (double axis : ItemBounds.measure(blueprint)) {
            footprint.add(axis);
        }

        String base = requested;
        if (!ItemCatalogItem.isValidId(base)) {
            base = Normalizer.normalize(name, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT)
                    .replaceAll("[^\\x00-\\x7F]", "").replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
            base = base.substring(0, Math.min(48, base.length()));
        }
        String blueprintJson = json.writeValueAsString(blueprint);
        for (int attempt = 1; ; attempt++) {
            String id = candidateId(base, attempt);
            entry.put("id", id).put("file", "imported/" + id + ".wild");
            ItemCatalogItem item = ItemCatalogItem.imported(id, json.writeValueAsString(entry), blueprintJson);
            if (baseMapper.insertIfAbsent(item) == 1) {
                return entry;
            }
        }
    }

    private static String candidateId(String base, int attempt) {
        if (base.isEmpty()) {
            return "item_" + attempt;
        }
        if (attempt == 1) {
            return base;
        }
        String suffix = "_" + attempt;
        return base.substring(0, Math.min(base.length(), 64 - suffix.length())) + suffix;
    }

    private static void validateId(String id) {
        if (!ItemCatalogItem.isValidId(id)) {
            throw new BusinessException(400, "物品 id 不合法");
        }
    }
}
