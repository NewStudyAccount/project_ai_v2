package com.projectai.scaffoldapp.modules.audit.facade;

import java.util.*;

public interface Audit {
    record Event(Long actor,String source,String action,String targetType,String target,
                 String requestId,String reason,Map<String,?> detail) {
        public Event { detail = Map.copyOf(detail); }
    }
    void success(Event event,long policy);
    void failure(Event event,boolean denied);
}
