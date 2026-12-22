package com.iretail.experimentation.admin;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = "com.iretail.experimentation.admin")
class AdminArchitectureTest {

    @ArchTest
    static final ArchRule service_must_not_depend_on_web =
            noClasses().that().resideInAPackage("com.iretail.experimentation.admin.service..")
                    .should().dependOnClassesThat().resideInAPackage("com.iretail.experimentation.admin.web..");

    @ArchTest
    static final ArchRule api_must_not_depend_on_spring =
            noClasses().that().resideInAPackage("com.iretail.experimentation.admin.api..")
                    .should().dependOnClassesThat().resideInAPackage("org.springframework..");
}
