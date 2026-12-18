package com.zzzlew.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zzzlew.domain.entity.ItemCatalogItem;
import org.apache.ibatis.annotations.Insert;

public interface ItemCatalogMapper extends BaseMapper<ItemCatalogItem> {
    @Insert("""
            INSERT INTO item_catalog_items (id, source, entry_json, blueprint_json)
            VALUES (#{id}, #{source}, #{entryJson,jdbcType=OTHER}, #{blueprintJson,jdbcType=OTHER})
            ON CONFLICT (id) DO NOTHING
            """)
    int insertIfAbsent(ItemCatalogItem item);
}
