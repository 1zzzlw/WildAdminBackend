package com.zzzlew.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import org.apache.ibatis.type.JdbcType;

@Getter
@Setter
@TableName("blueprints")
public class Blueprint {
    @TableId(type = IdType.INPUT)
    private String filename;
    private String sessionId;
    private String ownerId;
    private Integer categoryId;
    private String name;
    private Integer elementsCount;
    private Integer componentsCount;
    @TableField(jdbcType = JdbcType.OTHER)
    private String blueprintJson;
    private Boolean locked;
    private Long lockedAt;
    private String lockedBy;
    private Long createdAt;
    private Long updatedAt;
}
