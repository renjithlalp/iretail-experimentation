package com.iretail.experimentation.core;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = "com.iretail.experimentation.core")
class CoreArchitectureTest {

    @ArchTest
    static final ArchRule core_must_not_depend_on_spring =
            noClasses().that().resideInAPackage("com.iretail.experimentation.core..")
                    .should().dependOnClassesThat().resideInAPackage("org.springframework..");

    @ArchTest
    static final ArchRule core_must_not_depend_on_admin =
            noClasses().that().resideInAPackage("com.iretail.experimentation.core..")
                    .should().dependOnClassesThat().resideInAPackage("com.iretail.experimentation.admin..");

    @ArchTest
    static final ArchRule core_must_not_depend_on_ndc_library =
            noClasses().that().resideInAPackage("com.iretail.experimentation.core..")
                    .should().dependOnClassesThat().resideInAPackage("com.example..");
}
