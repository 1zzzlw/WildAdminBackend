package com.zzzlew.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.zzzlew.domain.entity.ItemCatalogItem;
import com.zzzlew.domain.entity.OperationReceipt;
import com.zzzlew.mapper.ItemCatalogMapper;
import com.zzzlew.mapper.OperationReceiptMapper;
import com.zzzlew.utils.JsonData;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

@Slf4j
@Component
@RequiredArgsConstructor
public class LegacyItemCatalogMigration implements ApplicationRunner {
    private static final String RECEIPT_ID = JsonData.sha256("item_catalog/imported:database-v1");
    private final BusinessStorage storage;
    private final ItemCatalogMapper catalog;
    private final OperationReceiptMapper receipts;
    private final JsonData json;

    @Override
    @Transactional(rollbackFor = IOException.class)
    public void run(ApplicationArguments args) throws IOException {
        Path directory = storage.catalog().resolve("imported");
        Path manifest = directory.resolve("manifest.json");
        if (!Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        OperationReceipt receipt = new OperationReceipt();
        receipt.setId(RECEIPT_ID);
        receipt.setResource("item_catalog/imported");
        if (receipts.insertIfAbsent(receipt) == 0) {
            return;
        }
        JsonNode entries = storage.read(manifest).path("items");
        if (!entries.isArray()) {
            throw new IOException("旧版导入物品清单格式无效");
        }
        for (JsonNode entry : entries) {
            String id = entry.path("id").asText();
            if (!ItemCatalogItem.isValidId(id)) {
                throw new IOException("旧版导入物品清单包含无效 ID：" + id);
            }
            Path file = directory.resolve(id + ".wild");
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                log.warn("跳过缺少 WILD 文件的旧版导入物品 {}", id);
                continue;
            }
            catalog.insertIfAbsent(ItemCatalogItem.imported(id, json.write(entry), json.write(storage.read(file))));
        }
    }
}
