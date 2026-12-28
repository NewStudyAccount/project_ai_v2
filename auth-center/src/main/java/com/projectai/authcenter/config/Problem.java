package com.projectai.authcenter.config;

public final class Problem extends RuntimeException {
    public final int status;
    public final String code;
    public final long retryAfter;

    public Problem(int status, String code) { this(status, code, 0); }
    public Problem(int status, String code, long retryAfter) {
        super(code);
        this.status = status;
        this.code = code;
        this.retryAfter = retryAfter;
    }

    public static void require(boolean valid) {
        if (!valid) throw new Problem(400, "INVALID_REQUEST");
    }

    public static void state(boolean valid) {
        if (!valid) throw new Problem(409, "STATE_CONFLICT");
    }

    public static void version(long actual, long requested) {
        if (actual != requested) throw new Problem(409, "VERSION_CONFLICT");
    }

    public static void allowed(boolean valid) {
        if (!valid) throw new Problem(403, "ACCESS_DENIED");
    }

    public static Problem missing() { return new Problem(404, "NOT_FOUND"); }
    public static Problem unavailable() { return new Problem(503, "DEPENDENCY_UNAVAILABLE"); }
    public static Problem invalidToken() { return new Problem(401, "INVALID_TOKEN"); }

    public String hint() {
        return switch (code) {
            case "RATE_LIMITED" -> "操作过于频繁，请稍后重试。";
            case "PASSWORD_REJECTED" -> "密码不符合要求，请更换密码。";
            case "AUTHENTICATION_FAILED" -> "登录失败，请检查账号和密码。";
            case "INVALID_TOKEN" -> "身份失效，请重新登录。";
            case "ACCESS_DENIED" -> "没有操作权限。";
            case "NOT_FOUND" -> "记录不存在。";
            case "LAST_SYSTEM_ADMIN" -> "请先保留另一名可用的系统管理员。";
            case "VERSION_CONFLICT", "STATE_CONFLICT" -> "状态已变化，请刷新后重试。";
            case "DUPLICATE_KEY" -> "标识已存在。";
            case "DEPENDENCY_UNAVAILABLE" -> "服务暂不可用，请稍后重试。";
            default -> "请检查输入。";
        };
    }
}
