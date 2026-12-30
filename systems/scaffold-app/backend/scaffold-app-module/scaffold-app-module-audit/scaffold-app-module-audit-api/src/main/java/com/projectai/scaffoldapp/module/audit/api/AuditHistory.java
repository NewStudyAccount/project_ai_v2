package com.projectai.scaffoldapp.module.audit.api;

import java.util.List;
import java.util.Map;

public interface AuditHistory {
    List<Map<String,Object>> forTarget(String type, String target, int limit, String cursor);
}
