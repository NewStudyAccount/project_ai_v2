package com.projectai.scaffoldapp.module.oss.service;

import com.projectai.scaffoldapp.module.system.api.Extension;
import java.util.*;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
public class OssExtension implements Extension {
    public static final String FILE="oss.file.read", UPLOAD="oss.file.upload",
        DELETE="oss.file.delete", REFERENCES="oss.file.reference",
        STORAGE="oss.storage.read", WRITE="oss.storage.write";
    public String module() { return "oss"; }
    public boolean enabled() { return true; }
    public List<Page> pages() {
        return List.of(new Page("ossFile","文件管理",FILE,"folder"),
                new Page("ossStorage","存储配置",STORAGE,"db"));
    }
    public List<Operation> operations() {
        var ranges=Set.of("SELF","ALL");
        return List.of(new Operation(FILE,"ossFile",ranges),new Operation(UPLOAD,"ossFile",Set.of()),
            new Operation(DELETE,"ossFile",ranges),new Operation(REFERENCES,"ossFile",ranges),
            new Operation(STORAGE,"ossStorage",Set.of()),new Operation(WRITE,"ossStorage",Set.of()));
    }
}
