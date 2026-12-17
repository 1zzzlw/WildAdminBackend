package com.zzzlew.server.impl;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zzzlew.domain.catalog.ItemAssetValidator;
import com.zzzlew.domain.catalog.ItemBounds;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.server.ItemCatalogService;
import com.zzzlew.storage.ItemCatalogStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class ItemCatalogServiceImpl implements ItemCatalogService {
    private final ItemCatalogStorage catalog;
    private final ItemAssetValidator validator;
    private final ObjectMapper json;

    @Override
    public Map<String, Object> list() throws IOException {
        List<ObjectNode> entries = catalog.entries();
        Map<String, Integer> categories = new LinkedHashMap<>();
        for (ObjectNode entry : entries) {
            String category = entry.path("category").asText("");
            categories.merge(category.isEmpty() ? "other" : category, 1, Integer::sum);
        }
        return Map.of("count", entries.size(), "categories", categories, "items", entries);
    }

    @Override
    public JsonNode get(String id) throws IOException {
        return catalog.get(id);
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
        ObjectNode entry = catalog.store(blueprint, name, requested, ItemBounds.measure(blueprint));
        return Map.of("item", entry, "ok", true);
    }

    @Override
    public Map<String, Object> delete(String id) throws IOException {
        catalog.delete(id);
        return Map.of("ok", true, "id", id);
    }
}
