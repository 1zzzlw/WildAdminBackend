package com.zzzlew.server;

import com.baomidou.mybatisplus.spring.service.IService;
import com.zzzlew.domain.dto.PasswordResetDTO;
import com.zzzlew.domain.dto.PasswordResetVerifyDTO;
import com.zzzlew.domain.dto.UserLoginDTO;
import com.zzzlew.domain.dto.UserRegisterDTO;
import com.zzzlew.domain.entity.User;
import com.zzzlew.domain.vo.AuthUserVO;
import com.zzzlew.security.ClientIdentity;

import java.util.Map;

public interface UserService extends IService<User> {
    // 凭据版本只用于签发会话，在服务端内部传递。
    record SignedIn(AuthUserVO user, String passwordVersion) {
    }

    SignedIn login(UserLoginDTO input, String clientIp);

    Map<String, Long> sendEmailCode(String email, String clientIp);

    SignedIn register(UserRegisterDTO input);

    Map<String, Long> sendPasswordResetCode(String email, String clientIp);

    Map<String, Object> verifyPasswordResetCode(PasswordResetVerifyDTO input, String clientIp);

    void resetPassword(PasswordResetDTO input, String clientIp);

    AuthUserVO session(ClientIdentity identity);

    void logLogout(ClientIdentity identity);
}
