package com.projectai.scaffoldapp.platform.persistence.id;

public final class IdGenerationException extends RuntimeException {
    public IdGenerationException(String message) {
        super(message);
    }

    public IdGenerationException(String message, Throwable cause) {
        super(message, cause);
    }
}
