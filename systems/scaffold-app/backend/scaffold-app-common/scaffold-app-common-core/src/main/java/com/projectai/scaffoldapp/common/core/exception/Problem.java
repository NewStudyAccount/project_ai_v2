package com.projectai.scaffoldapp.common.core.exception;

import java.util.*;

public final class Problem extends RuntimeException {
    public final int status;
    public final String code;
    public final List<?> conflicts;

    public Problem(int status) { this(status, defaultCode(status), List.of()); }
    public Problem(int status, String code) { this(status, code == null || code.isBlank() ? defaultCode(status) : code, List.of()); }
    public Problem(int status, List<?> conflicts) { this(status, defaultCode(status), conflicts); }
    private Problem(int status, String code, List<?> conflicts) {
        super(code);
        this.status = status;
        this.code = code;
        this.conflicts = conflicts;
    }

    private static String defaultCode(int status) {
        return switch (status) {
            case 400 -> "INVALID_REQUEST";
            case 401 -> "INVALID_TOKEN";
            case 403 -> "ACCESS_DENIED";
            case 404 -> "NOT_FOUND";
            case 409 -> "STATE_CONFLICT";
            case 412 -> "VERSION_CONFLICT";
            case 428 -> "PRECONDITION_REQUIRED";
            case 429 -> "RATE_LIMITED";
            default -> "DEPENDENCY_UNAVAILABLE";
        };
    }

    public static void check(boolean ok,int status) {
        if (!ok) throw new Problem(status);
    }

    public static String required(String value,int max) {
        check(value != null && !value.isBlank() && value.strip().length() <= max,400);
        return value.strip();
    }

    public static long localId(String value) {
        check(value != null && value.matches("[1-9][0-9]{17}"),400);
        try { return Long.parseLong(value); }
        catch (NumberFormatException e) { throw new Problem(400); }
    }

    public static long number(String value) {
        check(value != null && value.matches("[1-9][0-9]{0,18}"),400);
        try { return Long.parseLong(value); }
        catch (NumberFormatException e) { throw new Problem(400); }
    }

    public static void match(String header,long version) {
        check(header != null,428);
        check(header.equals("\"" + version + "\""),412);
    }
}
