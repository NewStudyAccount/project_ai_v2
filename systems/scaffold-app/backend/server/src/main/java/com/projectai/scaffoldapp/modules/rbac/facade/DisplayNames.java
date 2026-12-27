package com.projectai.scaffoldapp.modules.rbac.facade;

import java.util.*;

public interface DisplayNames {
    Map<Long,String> display(Actor actor,List<Long> ids);
}
