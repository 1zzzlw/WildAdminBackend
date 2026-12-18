package com.zzzlew.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zzzlew.domain.entity.OperationReceipt;
import org.apache.ibatis.annotations.Insert;

public interface OperationReceiptMapper extends BaseMapper<OperationReceipt> {
    @Insert("""
            INSERT INTO operation_receipts (id, resource, session_id, fingerprint)
            VALUES (#{id}, #{resource}, #{sessionId}, #{fingerprint})
            ON CONFLICT (id) DO NOTHING
            """)
    int insertIfAbsent(OperationReceipt receipt);
}
