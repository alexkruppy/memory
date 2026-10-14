package com.enterprise.memory.ai.gigachat;

import com.enterprise.memory.domain.error.MemoryException;

import java.time.Duration;

/**
 * Настройки подключения к GigaChat (Sber): OAuth-ключ, эндпоинты, модель и таймауты.
 *
 * @param authUrl        эндпоинт выдачи access_token (OAuth)
 * @param baseUrl        базовый URL API (chat/embeddings)
 * @param credentials    Authorization key (Base64 client_id:client_secret)
 * @param scope          область доступа, например GIGACHAT_API_PERS
 * @param model          идентификатор модели чата
 * @param temperature    температура по умолчанию (-1 — не задавать)
 * @param maxTokens      лимит токенов ответа (null — не задавать)
 * @param connectTimeout таймаут установки соединения
 * @param requestTimeout таймаут запроса
 * @param insecureTls    отключить проверку TLS (только для отладки)
 * @param caResource     classpath-ресурс с российским корневым CA
 */
public record GigaChatSettings(
        String authUrl,
        String baseUrl,
        String credentials,
        String scope,
        String model,
        double temperature,
        Integer maxTokens,
        Duration connectTimeout,
        Duration requestTimeout,
        boolean insecureTls,
        String caResource) {

    public GigaChatSettings {
        if (authUrl == null || authUrl.isBlank()) {
            authUrl = "https://ngw.devices.sberbank.ru:9443/api/v2/oauth";
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "https://gigachat.devices.sberbank.ru/api/v1";
        }
        if (scope == null || scope.isBlank()) {
            scope = "GIGACHAT_API_PERS";
        }
        if (model == null || model.isBlank()) {
            model = "GigaChat-2";
        }
        if (connectTimeout == null) {
            connectTimeout = Duration.ofSeconds(10);
        }
        if (requestTimeout == null) {
            requestTimeout = Duration.ofSeconds(60);
        }
        if (caResource == null || caResource.isBlank()) {
            caResource = "gigachat/ru-trusted-ca.pem";
        }
        if (credentials == null || credentials.isBlank()) {
            throw new MemoryException("GIGACHAT_CREDENTIALS_MISSING",
                    "Выбран провайдер gigachat, но не задан ключ авторизации "
                            + "(memory.ai.gigachat.credentials / GIGACHAT_CREDENTIALS).");
        }
    }
}
