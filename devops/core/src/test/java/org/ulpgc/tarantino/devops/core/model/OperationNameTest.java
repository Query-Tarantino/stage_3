package org.ulpgc.tarantino.devops.core.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OperationNameTest {

    @Test
    void readsTheAreaAndTheOperationOfADottedName() {
        OperationName name = OperationName.parse("integration-test.recovery");

        assertEquals(new OperationName("integration-test", "recovery"), name);
        assertEquals("integration-test.recovery", name.toString());
    }

    @Test
    void refusesANameWithoutAreaOrInUppercase() {
        assertThrows(IllegalArgumentException.class, () -> OperationName.parse("deploy"));
        assertThrows(IllegalArgumentException.class, () -> OperationName.parse("Deployment.deploy"));
        assertThrows(IllegalArgumentException.class, () -> OperationName.parse("deployment."));
    }
}
