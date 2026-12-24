package com.zzzlew.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zzzlew.domain.entity.ConversationSession;
import lombok.Getter;
import lombok.Setter;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface SessionMapper extends BaseMapper<ConversationSession> {
    @Getter
    @Setter
    class Summary extends ConversationSession {
        private String filename;
        private String blueprintName;
        private Integer elementsCount;
        private Integer componentsCount;
        private Boolean locked;
        private Long messageCount;
        private Long turnCount;
        private String blueprintMeta;
    }

    record Filter(boolean publicOnly, Integer limit, Long beforeTime, String beforeId,
                  String search, Integer categoryId) {
    }

    @Select("SELECT * FROM conversation_sessions WHERE session_id = #{id} FOR UPDATE")
    ConversationSession lockById(String id);

    @Insert("""
            INSERT INTO conversation_sessions (session_id, owner_id, metadata_json, created_at, updated_at)
            VALUES (#{sessionId}, #{ownerId}, #{metadataJson,jdbcType=OTHER}, #{createdAt}, #{updatedAt})
            ON CONFLICT (session_id) DO NOTHING
            """)
    void ensure(ConversationSession row);

    List<Summary> listSummaries(Filter filter);

    Summary getSummary(String id, boolean publicOnly, boolean counts);
}
