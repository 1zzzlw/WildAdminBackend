package com.zzzlew.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zzzlew.domain.entity.Blueprint;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

public interface BlueprintMapper extends BaseMapper<Blueprint> {
    record Filter(String query, Boolean locked, Integer categoryId, long offset, int limit) {
    }

    record SceneContent(String ownerId, String etag, String blueprintJson) {
    }

    SceneContent readScene(@Param("filename") String filename, @Param("etagNamespace") String etagNamespace,
                           @Param("matchAny") boolean matchAny, @Param("validators") List<String> validators);

    @Select("SELECT * FROM blueprints WHERE filename = #{filename} FOR UPDATE")
    Blueprint lockByFilename(String filename);

    @Select("""
            SELECT filename FROM blueprints
            WHERE session_id = #{sessionId} AND locked = TRUE
            ORDER BY filename LIMIT 1 FOR UPDATE
            """)
    String lockedFilename(String sessionId);

    @Select("""
            SELECT filename, category_id FROM blueprints
            WHERE session_id = #{sessionId} ORDER BY updated_at DESC, filename LIMIT 1
            """)
    Blueprint latest(String sessionId);

    @Select("""
            SELECT filename FROM blueprints
            WHERE session_id = #{sessionId} ORDER BY updated_at DESC, filename
            """)
    List<String> filenames(String sessionId);

    List<Blueprint> listSummaries(boolean publicOnly);

    List<Map<String, Object>> adminPage(Filter filter);

    long adminCount(Filter filter);
}
