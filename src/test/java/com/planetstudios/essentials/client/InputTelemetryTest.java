package com.planetstudios.essentials.client;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InputTelemetryTest {
    @AfterEach
    void clearTelemetry() {
        InputTelemetry.clearForTests();
    }

    @Test
    void countsLeftAndRightPressesIndependently() {
        InputTelemetry.recordMousePress(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        InputTelemetry.recordMousePress(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        InputTelemetry.recordMousePress(GLFW.GLFW_MOUSE_BUTTON_RIGHT);

        assertEquals(2, InputTelemetry.leftCps());
        assertEquals(1, InputTelemetry.rightCps());
    }

    @Test
    void ignoresNonPrimaryMouseButtons() {
        InputTelemetry.recordMousePress(GLFW.GLFW_MOUSE_BUTTON_MIDDLE);
        InputTelemetry.recordMousePress(7);

        assertEquals(0, InputTelemetry.leftCps());
        assertEquals(0, InputTelemetry.rightCps());
    }
}
