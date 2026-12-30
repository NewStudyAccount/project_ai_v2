package com.projectai.scaffoldapp.common.core.id;

public final class IdGenerationException extends RuntimeException {
    public IdGenerationException(String message) {
        super(message);
    }

    public IdGenerationException(String message, Throwable cause) {
        super(message, cause);
    }
}
