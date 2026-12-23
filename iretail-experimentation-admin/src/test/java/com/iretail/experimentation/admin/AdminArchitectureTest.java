package com.iretail.experimentation.admin;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = "com.iretail.experimentation.admin")
class AdminArchitectureTest {

    @ArchTest
    static final ArchRule admin_must_not_depend_on_spring =
            noClasses().should().dependOnClassesThat().resideInAPackage("org.springframework..");
}
