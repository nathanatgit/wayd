package com.nathanhanapps.wayd.privilege

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FreezeCommandTest {
    @Test fun disableAndEnableAreFixedTemplates() {
        assertEquals(listOf("pm", "disable-user", "--user", "current", "com.example.app"), Command.DisableUser("com.example.app").argv)
        assertEquals(listOf("pm", "enable", "--user", "current", "com.example.app"), Command.EnableUser("com.example.app").argv)
    }

    @Test fun rootRunnerRejectsATokenThatCouldEscapeTheCommand() {
        assertFalse(RootCommands.run(listOf("pm", "disable-user", "--user", "current", "com.x;id")))
        assertFalse(RootCommands.run(emptyList()))
    }
}
