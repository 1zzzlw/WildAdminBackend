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

    @Select("SELECT request_id, status FROM generation_jobs WHERE session_id = #{sessionId} FOR UPDATE")
    List<JobStatus> lockJobStatuses(String sessionId);

    @Select("SELECT to_regclass(#{relationName}) IS NOT NULL")
    boolean relationExists(String relationName);

    @Delete("""
            DELETE FROM wild_agent_checkpoints.checkpoint_writes
            WHERE thread_id IN (SELECT 'generation:' || request_id FROM generation_jobs WHERE session_id = #{sessionId})
            """)
    void deleteCheckpointWrites(String sessionId);

    @Delete("""
            DELETE FROM wild_agent_checkpoints.checkpoint_blobs
            WHERE thread_id IN (SELECT 'generation:' || request_id FROM generation_jobs WHERE session_id = #{sessionId})
            """)
    void deleteCheckpointBlobs(String sessionId);

    @Delete("""
            DELETE FROM wild_agent_checkpoints.checkpoints
            WHERE thread_id IN (SELECT 'generation:' || request_id FROM generation_jobs WHERE session_id = #{sessionId})
            """)
    void deleteCheckpoints(String sessionId);

    @Delete("""
            DELETE FROM generation_events
            WHERE request_id IN (SELECT request_id FROM generation_jobs WHERE session_id = #{sessionId})
            """)
    void deleteJobEvents(String sessionId);

    @Delete("DELETE FROM generation_jobs WHERE session_id = #{sessionId}")
    void deleteJobs(String sessionId);
}
