package com.codehub.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class AssistantCommandParserTest {
    @Test fun parsesOpenAppInSpanish() {
        assertEquals(AssistantCommand.OpenApp("YouTube"), AssistantCommandParser.parse("abre YouTube"))
    }

    @Test fun parsesCallButDoesNotExecuteIt() {
        assertEquals(AssistantCommand.Dial("55512345"), AssistantCommandParser.parse("llama al 55512345"))
    }

    @Test fun parsesMultiStepRoutineWithoutExecutingIt() {
        assertEquals(
            listOf("abre YouTube", "sube el volumen"),
            AssistantCommandParser.routineSteps("abre YouTube;\nsube el volumen"),
        )
    }

    @Test fun parsesPreparedSms() {
        assertEquals(AssistantCommand.PrepareMessage("55512345", "ya voy"), AssistantCommandParser.parse("prepara mensaje a 55512345 diciendo ya voy"))
    }

    @Test fun parsesTimerUnits() {
        assertEquals(AssistantCommand.SetTimer(300, "Code Assistant"), AssistantCommandParser.parse("temporizador 5 minutos"))
    }

    @Test fun rejectsUnknownCommandWithoutInventingAction() {
        assertEquals(AssistantCommand.Unknown("borra todos mis archivos"), AssistantCommandParser.parse("borra todos mis archivos"))
    }
}
