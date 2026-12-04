package com.apisentinel.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI apiSentinelOpenApi() {
        return new OpenAPI().info(new Info()
                .title("API Sentinel API")
                .version("1.0.0")
                .description("API endpoint monitoring, incident management, dashboard, and analytics.")
                .contact(new Contact().name("API Sentinel")));
    }
}
