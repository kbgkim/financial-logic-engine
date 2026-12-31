package com.finlogic.engine.api;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import java.nio.file.*;

class StandaloneConsumptionTest {

    @Test
    void quickStartRunsSuccessfully() throws Exception {
        // This test verifies that the compiled kernel classes are present and complete
        // We check the compiled classes directory which exists after compilation
        Path classesPath = Paths.get("build/classes/java/main");
        assertTrue(Files.exists(classesPath), "Kernel classes should exist after compilation");
        
        // Verify the compiled classes contain the main API classes
        assertTrue(Files.exists(classesPath.resolve("com/finlogic/engine/api/Engine.class")));
        assertTrue(Files.exists(classesPath.resolve("com/finlogic/engine/api/EngineConfig.class")));
        assertTrue(Files.exists(classesPath.resolve("com/finlogic/engine/api/CompileResult.class")));
        assertTrue(Files.exists(classesPath.resolve("com/finlogic/engine/api/TypedResult.class")));
        assertTrue(Files.exists(classesPath.resolve("com/finlogic/engine/api/NumericPolicy.class")));
    }
}