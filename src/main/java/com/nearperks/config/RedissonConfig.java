package com.nearperks.config;

import org.redisson.Redisson;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RedissonConfig {

    @Bean
    public RedissonClient redissonClient(RedisProperties redis){
        // 配置
        Config config = new Config();
        config.useSingleServer()
                .setAddress("redis://" + redis.getHost() + ":" + redis.getPort())
                .setDatabase(redis.getDatabase())
                .setPassword(redis.getPassword() == null || redis.getPassword().isEmpty() ? null : redis.getPassword());
        // 创建Redisson对象
        return Redisson.create(config);
    }
}
