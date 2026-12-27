package com.projectai.scaffoldapp.modules.rbac.facade;

import java.lang.annotation.*;

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Guard {
    enum Mode { PUBLIC, AUTHENTICATED, PERMISSION }
    enum Combination { SINGLE, ALL, ANY }
    Mode mode() default Mode.PERMISSION;
    String[] value() default {};
    Combination combination() default Combination.SINGLE;
    boolean admin() default false;
    boolean sensitive() default true;
}
