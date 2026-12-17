package com.zzzlew.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@TableName("operation_receipts")
public class OperationReceipt {
    @TableId(type = IdType.INPUT)
    private String id;
    private String resource;
    private String sessionId;
    private String fingerprint;
}
