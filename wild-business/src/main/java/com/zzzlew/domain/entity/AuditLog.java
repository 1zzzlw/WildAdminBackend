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
@TableName("audit_logs")
public class AuditLog {
    @TableId(type = IdType.INPUT)
    private String id;
    private String actorId;
    private String actorName;
    private String action;
    private String resource;
    private String sessionId;
    private String requestId;
    @TableField(jdbcType = JdbcType.OTHER)
    private String details;
    private Long createdAt;
}
