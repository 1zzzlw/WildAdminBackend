package com.zzzlew.server;

import com.baomidou.mybatisplus.spring.service.IService;
import com.zzzlew.domain.dto.UserLoginDTO;
import com.zzzlew.domain.dto.UserRegisterDTO;
import com.zzzlew.domain.entity.User;
import com.zzzlew.domain.vo.AuthUserVO;
import com.zzzlew.security.ClientIdentity;

import java.util.Map;

public interface UserService extends IService<User> {
    AuthUserVO login(UserLoginDTO input, String clientIp);

    Map<String, Long> sendEmailCode(String email, String clientIp);

    AuthUserVO register(UserRegisterDTO input);

    AuthUserVO session(ClientIdentity identity);

    void logLogout(ClientIdentity identity);
}
