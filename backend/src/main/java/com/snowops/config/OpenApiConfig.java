package com.snowops.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {
    @Bean
    OpenAPI snowOpsOpenApi() {
        return new OpenAPI().info(new Info()
            .title("SnowOps API")
            .version(ReleaseIdentity.SEMANTIC_VERSION)
            .description("Winter road operations: reason, route, time, coverage, cost and public report."));
    }
}

