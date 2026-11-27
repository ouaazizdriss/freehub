package com.freelancehub;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.docs.Documenter;

/** Les frontières des modules sont vérifiées à chaque build : un import non déclaré fait échouer le test. */
class ModularityTests {

    static final ApplicationModules MODULES = ApplicationModules.of(FreelanceHubApplication.class);

    @Test
    void modules_respect_declared_dependencies() {
        MODULES.verify();
    }

    @Test
    void writes_module_documentation() {
        new Documenter(MODULES).writeDocumentation();
    }
}
