package com.enterprise.memory.app.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** OpenAPI-документация со схемой API-ключа. */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI memoryOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Enterprise Memory API")
                        .version("0.1.0")
                        .description("Корпоративная память: знания, гибридный поиск, "
                                + "черновики договоров с цитатами, голосовой ввод.")
                        .contact(new Contact().name("Enterprise Memory")))
                .components(new Components().addSecuritySchemes("apiKey", new SecurityScheme()
                        .type(SecurityScheme.Type.APIKEY)
                        .in(SecurityScheme.In.HEADER)
                        .name("X-API-Key")))
                .addSecurityItem(new SecurityRequirement().addList("apiKey"));
    }
}