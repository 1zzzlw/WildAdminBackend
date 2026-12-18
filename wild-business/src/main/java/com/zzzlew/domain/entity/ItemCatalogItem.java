package com.zzzlew.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import org.apache.ibatis.type.JdbcType;

import java.util.regex.Pattern;

@Getter
@Setter
@TableName("item_catalog_items")
public class ItemCatalogItem {
    public static final String IMPORTED = "imported";
    private static final Pattern VALID_ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");

    @TableId(type = IdType.INPUT)
    private String id;
    private String source;
    @TableField(jdbcType = JdbcType.OTHER)
    private String entryJson;
    @TableField(jdbcType = JdbcType.OTHER)
    private String blueprintJson;

    public static boolean isValidId(String id) {
        return VALID_ID.matcher(id).matches();
    }

    public static ItemCatalogItem imported(String id, String entryJson, String blueprintJson) {
        ItemCatalogItem item = new ItemCatalogItem();
        item.setId(id);
        item.setSource(IMPORTED);
        item.setEntryJson(entryJson);
        item.setBlueprintJson(blueprintJson);
        return item;
    }
}
