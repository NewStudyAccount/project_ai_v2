package com.projectai.authcenter.config.id;

import org.springframework.dao.DataAccessResourceFailureException;

public final class IdGenerationException extends DataAccessResourceFailureException {
    IdGenerationException(String reason, Throwable cause) { super(reason, cause); }
}
