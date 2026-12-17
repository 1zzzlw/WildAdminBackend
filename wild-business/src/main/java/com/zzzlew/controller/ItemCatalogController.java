package com.zzzlew.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.zzzlew.domain.catalog.ItemAssetValidator;
import com.zzzlew.server.ItemCatalogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/api/item-catalog")
@RequiredArgsConstructor
public class ItemCatalogController {
    private final ItemCatalogService items;

    @GetMapping
    public Map<String, Object> list() throws IOException {
        return items.list();
    }

    @GetMapping("/{id}")
    public JsonNode get(@PathVariable String id) throws IOException {
        return items.get(id);
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> upload(@RequestPart MultipartFile file) throws IOException {
        try (var stream = file.getInputStream()) {
            return items.importItem(file.getOriginalFilename(), stream.readNBytes(ItemAssetValidator.MAX_BYTES + 1));
        }
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable String id) throws IOException {
        return items.delete(id);
    }
}
