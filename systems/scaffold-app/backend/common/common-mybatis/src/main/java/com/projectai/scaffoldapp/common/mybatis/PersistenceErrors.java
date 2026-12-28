package com.projectai.scaffoldapp.common.mybatis;

import com.projectai.scaffoldapp.common.core.exception.Problem;
import com.projectai.scaffoldapp.common.web.HttpErrors;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE + 50)
public class PersistenceErrors {
    private final HttpErrors errors;

    public PersistenceErrors(HttpErrors errors) {
        this.errors = errors;
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    public ResponseEntity<?> handle(HttpServletRequest request, RuntimeException failure) {
        return errors.response(request, new Problem(failure instanceof DuplicateKeyException ? 409 : 503));
    }
}
