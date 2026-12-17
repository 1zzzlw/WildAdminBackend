package com.zzzlew.mapper;

import lombok.Getter;
import lombok.Setter;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface AgentTurnMapper {
    @Getter
    @Setter
    class JobStatus {
        private String requestId;
        private String status;
    }

    @Select("SELECT payload_json FROM agent_turns WHERE session_id = #{sessionId} ORDER BY position")
    List<String> listJson(String sessionId);

    @Delete("DELETE FROM agent_turns WHERE session_id = #{sessionId}")
    void deleteBySession(String sessionId);

    @Insert("""
            INSERT INTO agent_turns (session_id, request_id, position, payload_json) VALUES
            (#{sessionId}, #{requestId}, #{position}, #{payload,jdbcType=OTHER})
            """)
    void insert(String sessionId, String requestId, int position, String payload);

    @Select("SELECT request_id, status FROM generation_jobs WHERE session_id = #{sessionId}")
    List<JobStatus> jobStatuses(String sessionId);

    @Select("SELECT EXISTS(SELECT 1 FROM generation_jobs WHERE session_id = #{sessionId})")
    boolean hasJobs(String sessionId);
}
