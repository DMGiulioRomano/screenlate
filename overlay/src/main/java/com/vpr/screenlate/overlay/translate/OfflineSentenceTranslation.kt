package com.vpr.screenlate.overlay.translate

import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.MappedText
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.overlay.R
import com.vpr.screenlate.overlay.wholesentence.ChineseText
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformLatest

/** Whether Offline Translator can translate, for the settings page. */
enum class TranslatorStatus { NOT_INSTALLED, NOT_TRUSTED, CHINESE_MISSING, TARGET_MISSING, NO_ANSWER, READY }

/**
 * Translates Chinese sentences with the Offline Translator app installed on the phone, when the user has it and leaves
 * it on in the settings.
 */
@Singleton
class OfflineSentenceTranslation @Inject internal constructor(
    private val app: TranslatorApp,
    private val client: TranslatorClient,
    private val settings: TranslatorSettings,
) : SentenceTranslation {
    override fun available(language: Language): Flow<Boolean> = if (language == Language.CHINESE) {
        combine(settings.choice, app.states) { choice, state -> choice.enabled && state == TranslatorAppState.TRUSTED }
            .distinctUntilChanged()
    } else {
        flowOf(false)
    }

    override suspend fun translate(sentence: String, language: Language): TranslationResult {
        val choice = settings.choice.first()
        if (language != Language.CHINESE || !choice.enabled) return TranslationResult.Failure()
        return when (val answer = ask(sentence, choice.target)) {
            is TranslatorAnswer.Translated -> HtmlText.decode(answer.html).trim().takeIf { it.isNotEmpty() }
                ?.let { TranslationResult.Success(it, R.string.overlay_translation_source, choice.target.code) }
                ?: TranslationResult.Failure()
            TranslatorAnswer.AppMissing -> TranslationResult.Failure(R.string.overlay_translation_app_missing)
            TranslatorAnswer.AppUntrusted -> TranslationResult.Failure(R.string.overlay_translation_app_untrusted)
            TranslatorAnswer.SourceMissing -> TranslationResult.Failure(R.string.overlay_translation_chinese_missing)
            TranslatorAnswer.TargetMissing -> TranslationResult.Failure(R.string.overlay_translation_italian_missing)
            TranslatorAnswer.NoAnswer -> TranslationResult.Failure(R.string.overlay_translation_no_answer)
            TranslatorAnswer.Failed -> TranslationResult.Failure()
        }
    }

    /**
     * What a translation would find now, checked again after each value of [recheck], a changed choice, and when the app
     * comes or goes; null while it is being checked and while translation is off, when the app is not asked anything.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun status(recheck: Flow<*>): Flow<TranslatorStatus?> =
        combine(settings.choice, app.states, recheck) { choice, _, _ -> choice }.transformLatest { choice ->
            emit(null)
            if (choice.enabled) emit(status(choice.target))
        }

    /** Asks for a translation of [SAMPLE]: the app tells in no other way which languages it has. */
    internal suspend fun status(target: TranslationTarget): TranslatorStatus = when (ask(SAMPLE, target)) {
        is TranslatorAnswer.Translated -> TranslatorStatus.READY
        TranslatorAnswer.AppMissing -> TranslatorStatus.NOT_INSTALLED
        TranslatorAnswer.AppUntrusted -> TranslatorStatus.NOT_TRUSTED
        TranslatorAnswer.SourceMissing -> TranslatorStatus.CHINESE_MISSING
        TranslatorAnswer.TargetMissing -> TranslatorStatus.TARGET_MISSING
        TranslatorAnswer.NoAnswer, TranslatorAnswer.Failed -> TranslatorStatus.NO_ANSWER
    }

    private suspend fun ask(sentence: String, target: TranslationTarget): TranslatorAnswer {
        val request = ChineseText.withPausesWritten(SimplifiedSpelling.of(simplified(sentence)))
        val answer = client.translateHtml(HtmlText.encode(request), CHINESE, target.code)
        // English is part of the app, so only the way from Chinese can be missing.
        val englishMissing = answer == TranslatorAnswer.TargetMissing && target == TranslationTarget.ENGLISH
        return if (englishMissing) TranslatorAnswer.SourceMissing else answer
    }

    /**
     * [sentence] as it is asked for: in Simplified characters, so Traditional text needs no model of its own. Only a
     * sentence that is Traditional as a whole changes. In a Simplified one the same characters can be right as they
     * are, as 乾 in 乾隆.
     */
    private fun simplified(sentence: String): String {
        val support = Language.CHINESE.support
        if (support.scriptOf(sentence) != TRADITIONAL) return sentence
        return support.inScript(MappedText.identity(sentence), SIMPLIFIED).firstOrNull()?.text ?: sentence
    }

    private companion object {
        /** Offline Translator's name for Chinese in Simplified characters. */
        const val CHINESE = "zh"
        const val SIMPLIFIED = "zh-Hans"
        const val TRADITIONAL = "zh-Hant"

        /** "Hello." */
        const val SAMPLE = "你好。"
    }
}
