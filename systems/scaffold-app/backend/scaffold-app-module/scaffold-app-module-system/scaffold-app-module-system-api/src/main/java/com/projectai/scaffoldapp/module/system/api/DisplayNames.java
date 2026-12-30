package com.projectai.scaffoldapp.module.system.api;

import java.util.*;

public interface DisplayNames {
    Map<Long,String> display(Actor actor,List<Long> ids);
}
