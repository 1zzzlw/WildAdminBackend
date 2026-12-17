package com.zzzlew.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface ConversationMessageMapper {
    @Select("SELECT payload_json FROM conversation_messages WHERE session_id = #{sessionId} ORDER BY position")
    List<String> listJson(String sessionId);

    @Select("SELECT message_id FROM conversation_messages WHERE session_id = #{sessionId}")
    List<String> messageIds(String sessionId);

    @Select("SELECT COALESCE(MAX(position), -1) FROM conversation_messages WHERE session_id = #{sessionId}")
    int lastPosition(String sessionId);

    @Insert("""
            INSERT INTO conversation_messages (session_id, message_id, position, payload_json)
            VALUES (#{sessionId}, #{messageId}, #{position}, #{payload,jdbcType=OTHER})
            """)
    void insert(String sessionId, String messageId, int position, String payload);
}
