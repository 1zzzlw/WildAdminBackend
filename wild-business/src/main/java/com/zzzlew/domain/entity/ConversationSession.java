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
@TableName("conversation_sessions")
public class ConversationSession {
    @TableId(type = IdType.INPUT)
    private String sessionId;
    private String ownerId;
    private Integer categoryId;
    @TableField(jdbcType = JdbcType.OTHER)
    private String metadataJson;
    private Long createdAt;
    private Long updatedAt;
}
