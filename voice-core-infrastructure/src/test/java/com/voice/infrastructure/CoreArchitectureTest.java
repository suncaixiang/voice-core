package com.voice.infrastructure;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.core.importer.Location;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * 本模块不能依赖客户端或后台的类型。
 */
@AnalyzeClasses(packages = "com.voice", importOptions = CoreArchitectureTest.MainClassesOnly.class)
class CoreArchitectureTest {

    /** 基础设施模块不引用 App 或 Admin。 */
    @ArchTest
    static final ArchRule coreDoesNotDependOnAppOrAdmin = noClasses()
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("com.voice.app..", "com.voice.admin..");

    /**
     * 只分析当前模块编译出的主类。
     */
    public static final class MainClassesOnly implements ImportOption {
        @Override
        public boolean includes(Location location) {
            return location.asURI().toString().contains("/target/classes/");
        }
    }
}
