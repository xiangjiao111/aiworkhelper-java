package com.aiwork.helper.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * JWT配置属性
 * 对应Go版本: internal/config/Config.Jwt
 */
@Data
@Component
@ConfigurationProperties(prefix = "jwt")
public class JwtProperties {

    /**
     * JWT签名密钥
     * 对应Go: Config.Jwt.Secret
     */
    private String secret = "kuangbiao.camps";

    /**
     * Token过期时间（秒）
     * 对应Go: Config.Jwt.Expire
     */
    private Long expire = 8640000L; // 100天
}
