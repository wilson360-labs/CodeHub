package com.codehub.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class AssistantCommandParserTest {
    @Test fun parsesSpanishOpenAppCommand() {
        assertEquals(AssistantCommand.OpenApp("YouTube"), AssistantCommandParser.parse("Abre YouTube"))
    }

    @Test fun parsesEnglishOpenAppCommandAndNormalizesWhitespace() {
        assertEquals(AssistantCommand.OpenApp("Maps"), AssistantCommandParser.parse("  launch   Maps  "))
    }

    @Test fun leavesUnsupportedCommandAsUnknown() {
        assertEquals(AssistantCommand.Unknown("llama a casa"), AssistantCommandParser.parse("llama a casa"))
    }
}
