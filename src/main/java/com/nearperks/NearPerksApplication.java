package com.nearperks;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.EnableAspectJAutoProxy;

@EnableAspectJAutoProxy(exposeProxy = true)
@MapperScan("com.nearperks.mapper")
@SpringBootApplication
public class NearPerksApplication {

    public static void main(String[] args) {
        SpringApplication.run(NearPerksApplication.class, args);
    }

}
