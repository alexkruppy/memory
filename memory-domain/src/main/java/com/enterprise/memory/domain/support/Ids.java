package com.enterprise.memory.domain.support;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Генерация идентификаторов. Детерминированные идентификаторы (UUID v3)
 * обеспечивают идемпотентность повторной обработки одного и того же контента.
 */
public final class Ids {

    private Ids() {
    }

    public static String random() {
        return UUID.randomUUID().toString();
    }

    public static String deterministic(String... parts) {
        String joined = String.join("\u0000", parts);
        return UUID.nameUUIDFromBytes(joined.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
