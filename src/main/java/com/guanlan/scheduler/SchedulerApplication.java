package com.guanlan.scheduler;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 智能排课系统启动入口。
 *
 * <p>MapperScan 的作用：告诉 MyBatis-Plus 去这个包下找数据访问接口，
 * 省掉每个 Mapper 都写一遍 @Mapper 注解。</p>
 */
@SpringBootApplication
@MapperScan("com.guanlan.scheduler.mapper")
public class SchedulerApplication {

    public static void main(String[] args) {
        SpringApplication.run(SchedulerApplication.class, args);
    }
}
