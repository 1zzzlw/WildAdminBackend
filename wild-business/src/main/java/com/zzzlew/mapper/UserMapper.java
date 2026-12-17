package com.zzzlew.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zzzlew.domain.entity.User;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface UserMapper extends BaseMapper<User> {
    @Select("SELECT * FROM users WHERE id = #{id} FOR UPDATE")
    User lockById(String id);

    @Select("SELECT id FROM users WHERE identity = 2 AND status = 'active' ORDER BY id FOR UPDATE")
    List<String> lockActiveAdmins();

    List<User> adminPage(String query, String status, long offset, int limit);

    long adminCount(String query, String status);
}
