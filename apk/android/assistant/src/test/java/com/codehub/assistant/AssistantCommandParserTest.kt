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

    @Test fun parsesEcosystemActivities() {
        assertEquals(AssistantCommand.OpenEcosystem("open_my_apps"), AssistantCommandParser.parse("abre mis apps"))
        assertEquals(AssistantCommand.OpenEcosystem("open_store"), AssistantCommandParser.parse("abre la tienda"))
        assertEquals(AssistantCommand.OpenEcosystem("codebeat_play"), AssistantCommandParser.parse("abre codebeat"))
        assertEquals(AssistantCommand.OpenEcosystem("open_assistant_settings"), AssistantCommandParser.parse("abre ajustes del asistente"))
    }

    @Test fun parsesWebSearchAndConversationalCommands() {
        assertEquals(AssistantCommand.WebSearch("android kotlin"), AssistantCommandParser.parse("busca android kotlin en la web"))
        assertEquals(AssistantCommand.Help, AssistantCommandParser.parse("qué puedes hacer"))
        assertEquals(AssistantCommand.Repeat, AssistantCommandParser.parse("repite"))
    }

    @Test fun removesPolitenessWithoutRemovingWordsInsideCommands() {
        assertEquals(AssistantCommand.Help, AssistantCommandParser.parse("¿Qué puedes hacer?"))
        assertEquals(AssistantCommand.Help, AssistantCommandParser.parse("por favor, qué sabes hacer"))
        assertEquals(AssistantCommand.CurrentTime, AssistantCommandParser.parse("oye, dime la hora"))
    }

    @Test fun preservesDictatedMessageCaseAndAccents() {
        assertEquals(
            AssistantCommand.PrepareMessage("María", "Llegaré a las 8:30."),
            AssistantCommandParser.parse("prepara mensaje a María diciendo Llegaré a las 8:30."),
        )
    }

    @Test fun rejectsIncompleteOrOversizedRoutine() {
        assertEquals(null, AssistantRoutinePlan.parse("Vacía", " ; \n "))
        assertEquals(null, AssistantRoutinePlan.parse("Larga", List(13) { "dime la hora" }.joinToString(";")))
        assertEquals(null, AssistantRoutinePlan.parse("Inválida", "dime la hora; borra todos mis archivos"))
    }

    @Test fun acceptsTwelveRoutineSteps() {
        val plan = AssistantRoutinePlan.parse("Hora", List(12) { "dime la hora" }.joinToString(";"))
        assertEquals(12, plan?.steps?.size)
    }

    @Test fun distinguishesTurningOnAndOff() {
        assertEquals(AssistantCommand.SetTorch(true), AssistantCommandParser.parse("activa linterna"))
        assertEquals(AssistantCommand.SetTorch(false), AssistantCommandParser.parse("desactiva linterna"))
        assertEquals(AssistantCommand.SetDarkMode(false), AssistantCommandParser.parse("desactiva modo oscuro"))
        assertEquals(AssistantCommand.SetBatterySaver(false), AssistantCommandParser.parse("desactiva ahorro de batería"))
    }
}
