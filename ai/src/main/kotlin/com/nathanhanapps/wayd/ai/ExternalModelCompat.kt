package com.nathanhanapps.wayd.ai

/** Why a listed model probably cannot answer WAYD's `/chat/completions` requests. */
enum class ModelIssue { REALTIME, SPEECH, IMAGE, EMBEDDING, OTHER_API }

/**
 * Name-based guess at models that a server lists under `/models` but that do not take ordinary chat requests (Gemini lists live,
 * speech, image, embedding and agent models alongside chat ones). Only a hint for the picker: an unknown name returns null, and
 * the user can still choose any model.
 */
object ExternalModelCompat {
    private val rules = listOf(
        ModelIssue.REALTIME to Regex("(^|[-_.])live([-_.]|$)|realtime|native-audio"),
        ModelIssue.SPEECH to Regex("(^|[-_.])tts([-_.]|$)|transcribe|whisper|speech"),
        ModelIssue.IMAGE to Regex("(^|[-_.])image([-_.]|$)|imagen|nano-banana|dall-e|gpt-image|stable-diffusion|flux"),
        ModelIssue.EMBEDDING to Regex("embed|(^|[-_.])aqa([-_.]|$)|rerank|moderation"),
        ModelIssue.OTHER_API to Regex("lyria|(^|[-_.])veo|genie|sora|deep-research|antigravity|computer-use|(^|[-_.])omni([-_.]|$)"),
    )

    fun issue(modelId: String): ModelIssue? {
        val name = modelId.trim().lowercase().substringAfterLast('/')
        if (name.isEmpty()) return null
        return rules.firstOrNull { it.second.containsMatchIn(name) }?.first
    }
}
