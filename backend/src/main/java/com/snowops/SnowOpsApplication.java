package com.snowops;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class SnowOpsApplication {
    public static void main(String[] args) {
        SpringApplication.run(SnowOpsApplication.class, args);
    }
}
