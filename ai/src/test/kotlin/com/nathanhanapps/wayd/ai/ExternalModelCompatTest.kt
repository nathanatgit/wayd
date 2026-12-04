package com.nathanhanapps.wayd.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExternalModelCompatTest {
    @Test fun chatModelsPass() {
        for (m in listOf("models/gemini-3.8-flash", "gemini-4-carbon", "gemini-flash-latest", "gemma-4-31b-it", "gpt-4o", "qwen3.5:9b", "llama3.1", "models/gemini-3.1-flash-lite")) {
            assertNull(m, ExternalModelCompat.issue(m))
        }
    }

    @Test fun nonChatModelsAreFlagged() {
        assertEquals(ModelIssue.REALTIME, ExternalModelCompat.issue("models/gemini-3.8-live"))
        assertEquals(ModelIssue.REALTIME, ExternalModelCompat.issue("models/gemini-2.5-flash-native-audio-latest"))
        assertEquals(ModelIssue.REALTIME, ExternalModelCompat.issue("gemini-4-live-translate"))
        assertEquals(ModelIssue.SPEECH, ExternalModelCompat.issue("models/gemini-3.8-flash-tts"))
        assertEquals(ModelIssue.SPEECH, ExternalModelCompat.issue("gemini-3.5-transcribe"))
        assertEquals(ModelIssue.IMAGE, ExternalModelCompat.issue("models/gemini-3.1-flash-image-preview"))
        assertEquals(ModelIssue.IMAGE, ExternalModelCompat.issue("nano-banana-pro-preview"))
        assertEquals(ModelIssue.EMBEDDING, ExternalModelCompat.issue("models/gemini-embedding-2"))
        assertEquals(ModelIssue.EMBEDDING, ExternalModelCompat.issue("models/aqa"))
        assertEquals(ModelIssue.OTHER_API, ExternalModelCompat.issue("models/gemini-omni-1.2-flash"))
        assertEquals(ModelIssue.OTHER_API, ExternalModelCompat.issue("models/lyria-3.5"))
        assertEquals(ModelIssue.OTHER_API, ExternalModelCompat.issue("deep-research-preview-04-2026"))
    }
}
