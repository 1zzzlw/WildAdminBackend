package com.zzzlew.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@TableName("users")
public class User {
    @TableId(type = IdType.INPUT)
    private String id;
    private String username;
    private String email;
    private String passwordHash;
    private Integer identity;
    private String status;
    private Long createdAt;
    private Integer operationsDailyLimit;
    private Integer aiDailyLimit;
    private Integer operationsRemaining;
    private Integer aiRemaining;
    private Integer operationsUsed;
    private Integer aiUsed;
    private Long usageResetAt;
}
