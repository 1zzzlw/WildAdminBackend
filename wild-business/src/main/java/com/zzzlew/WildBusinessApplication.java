package com.zzzlew;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.mybatis.spring.annotation.MapperScan;

/**
 * @Auther: zzzlew
 * @Date: 2026/12/17 - 12 - 17 - 10:20
 * @Description: com.zzzlew
 * @version: 1.0
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@MapperScan("com.zzzlew.mapper")
public class WildBusinessApplication {
    public static void main(String[] args) {
        SpringApplication.run(WildBusinessApplication.class, args);
    }
}
