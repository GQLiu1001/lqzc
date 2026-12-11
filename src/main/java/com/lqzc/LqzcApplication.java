package com.lqzc;

import com.flexpool.config.annotation.EnableFlexPool;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;
@MapperScan("com.lqzc.mapper")
@SpringBootApplication
@EnableScheduling
@EnableFlexPool
public class LqzcApplication {

    public static void main(String[] args) {
        SpringApplication.run(LqzcApplication.class, args);
    }

}
