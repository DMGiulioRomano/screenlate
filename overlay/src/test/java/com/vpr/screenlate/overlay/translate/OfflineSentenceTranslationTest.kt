package com.vpr.screenlate.overlay.translate

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.log.AppLog
import com.vpr.screenlate.core.common.log.LogFile
import com.vpr.screenlate.overlay.R
import dev.davidv.translator.ErrorType
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineSentenceTranslationTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val app = FakeTranslatorApp()
    private val service = FakeTranslatorService()
    private val connector = FakeConnector(service)
    private val settings = TranslatorSettings(MemoryDataStore()) { "it" }

    private fun TestScope.translation(): OfflineSentenceTranslation {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val client = TranslatorClient(app, connector, backgroundScope, dispatcher, TranslatorClient.Times())
        return OfflineSentenceTranslation(app, client, settings)
    }

    private suspend fun SentenceTranslation.chinese(sentence: String) = translate(sentence, Language.CHINESE)

    private fun textOf(result: TranslationResult) = (result as TranslationResult.Success).text

    private fun JsonObject.text(key: String) = get(key)?.jsonPrimitive?.content

    /** The text of a string is its number, so tests can tell which one is shown. */
    private val string: (Int) -> String = { "string $it" }

    @After
    fun `the method that logs the text is never used`() {
        assertThat(service.loggedCalls).isEqualTo(0)
    }

    @Test
    fun `it is available for Chinese alone, while the app is installed and the setting is on`() = runTest {
        val translation = translation()
        val seen = mutableListOf<Boolean>()
        app.states.value = TranslatorAppState.MISSING
        translation.available(Language.CHINESE).onEach { seen += it }.launchIn(backgroundScope)
        runCurrent()
        assertThat(seen).containsExactly(false)

        app.states.value = TranslatorAppState.TRUSTED
        runCurrent()
        app.states.value = TranslatorAppState.MISSING
        runCurrent()
        app.states.value = TranslatorAppState.UNTRUSTED
        runCurrent()
        assertThat(seen).containsExactly(false, true, false).inOrder()

        app.states.value = TranslatorAppState.TRUSTED
        runCurrent()
        settings.setEnabled(false)
        runCurrent()
        assertThat(seen).containsExactly(false, true, false, true, false).inOrder()

        settings.setEnabled(true)
        for (language in Language.entries) {
            assertThat(translation.available(language).first()).isEqualTo(language == Language.CHINESE)
        }
        // Knowing it takes no connection.
        assertThat(connector.connections).isEqualTo(0)
    }

    @Test
    fun `other languages and a setting that is off send nothing`() = runTest {
        val translation = translation()
        assertThat(translation.translate("猫が好き。", Language.JAPANESE)).isEqualTo(TranslationResult.Failure())
        settings.setEnabled(false)
        assertThat(translation.chinese("我喜欢猫。")).isEqualTo(TranslationResult.Failure())
        assertThat(connector.connections).isEqualTo(0)
    }

    @Test
    fun `the sentence is translated into the chosen language and marked as automatic`() = runTest {
        val translation = translation()
        service.answer = { it.callback.onTranslationResult(if (it.to == "it") "Mi piacciono i gatti." else "I like cats.") }

        assertThat(translation.chinese("我喜欢猫。"))
            .isEqualTo(TranslationResult.Success("Mi piacciono i gatti.", R.string.overlay_translation_source, "it"))
        settings.setTarget(TranslationTarget.ENGLISH)
        assertThat(translation.chinese("我喜欢猫。"))
            .isEqualTo(TranslationResult.Success("I like cats.", R.string.overlay_translation_source, "en"))
        assertThat(service.requests.map { it.from }.distinct()).containsExactly("zh")
    }

    @Test
    fun `special characters go as html and come back as text`() = runTest {
        service.answer = { it.callback.onTranslationResult(it.html) }
        val sentence = """他说："A & B < C > D"，'你好'。"""

        assertThat(textOf(translation().chinese(sentence))).isEqualTo(sentence)
        assertThat(service.requests.single().html)
            .isEqualTo("他说：&quot;A &amp; B &lt; C &gt; D&quot;，&#39;你好&#39;。")
    }

    @Test
    fun `an answer without text is no translation`() = runTest {
        service.answer = { it.callback.onTranslationResult(" &nbsp; ") }
        assertThat(translation().chinese("我喜欢猫。")).isEqualTo(TranslationResult.Failure())
    }

    @Test
    fun `a traditional sentence is asked for in simplified characters and shown as it is written`() = runTest {
        val translation = translation()
        val sentence = "他騎在馬上，銀行行長還了錢。"
        val shown = translation.forPopup(string, sentence, Language.CHINESE)

        val request = service.requests.single()
        assertThat(request.html).isEqualTo("他骑在马上，银行行长还了钱。")
        assertThat(request.from).isEqualTo("zh")
        assertThat(shown.text("sentence")).isEqualTo(sentence)
    }

    @Test
    fun `a simplified sentence is asked for as it is written`() = runTest {
        val translation = translation()
        // 乾 stays in this name; in Traditional text it is also the character of 干.
        for (sentence in listOf("乾隆皇帝来了，说了很多话。", "你好。", "他吃醋了")) translation.chinese(sentence)

        assertThat(service.requests.map { it.html })
            .containsExactly("乾隆皇帝来了，说了很多话。", "你好。", "他吃醋了").inOrder()
    }

    @Test
    fun `a space between two chinese characters is asked for as a comma and shown as a space`() = runTest {
        val translation = translation()
        val asked = mapOf(
            "大伯 不能就这样完了" to "大伯，不能就这样完了",
            "够了 今晚的事\u3000不许传出去" to "够了，今晚的事，不许传出去",
            "大伯 不能這樣說" to "大伯，不能这样说",
            // No pause: Latin text, a number, punctuation that is there already, and letters set apart.
            "我用 iPhone 拍了 3 张" to "我用 iPhone 拍了 3 张",
            "够了！ 今晚的事" to "够了！ 今晚的事",
            "每 个 字 都 分 开" to "每个字都分开",
            // A word said again and again is no title.
            "不 不 不 我不去" to "不，不，不，我不去",
        )
        for (sentence in asked.keys) {
            assertThat(translation.forPopup(string, sentence, Language.CHINESE).text("sentence")).isEqualTo(sentence)
        }
        assertThat(service.requests.map { it.html }).containsExactlyElementsIn(asked.values).inOrder()
    }

    @Test
    fun `words the table of characters leaves traditional are asked for in simplified ones`() = runTest {
        val translation = translation()
        val asked = mapOf(
            "這讓我覺得噁心" to "这让我觉得恶心",
            "他反覆說了三次" to "他反复说了三次",
            "請盡快回覆我" to "请尽快回复我",
            "這只是藉口" to "这只是借口",
            "他是衞生署的人，正在閲讀" to "他是卫生署的人，正在阅读",
            // Nothing in it is Traditional alone.
            "他反覆看了三次" to "他反复看了三次",
            // The same characters in other words.
            "大雪覆蓋了大地，顛覆了一切" to "大雪覆盖了大地，颠覆了一切",
            "現場一片狼藉，她需要慰藉" to "现场一片狼藉，她需要慰藉",
            "雪反覆蓋了路" to "雪反覆盖了路",
        )
        for (sentence in asked.keys) {
            assertThat(translation.forPopup(string, sentence, Language.CHINESE).text("sentence")).isEqualTo(sentence)
        }
        assertThat(service.requests.map { it.html }).containsExactlyElementsIn(asked.values).inOrder()
    }

    @Test
    fun `each problem has its own message`() = runTest {
        val translation = translation()
        suspend fun messageFor(sentence: String) = (translation.chinese(sentence) as TranslationResult.Failure).message

        service.answer = { it.callback.fail(ErrorType.DETECTED_BUT_UNAVAILABLE, "Chinese (简体)") }
        assertThat(messageFor("一")).isEqualTo(R.string.overlay_translation_chinese_missing)
        service.answer = { it.callback.fail(ErrorType.UNEXPECTED, message = "Language pair zh -> it not installed") }
        assertThat(messageFor("二")).isEqualTo(R.string.overlay_translation_italian_missing)
        // Into English nothing but Chinese can be missing.
        settings.setTarget(TranslationTarget.ENGLISH)
        assertThat(messageFor("二")).isEqualTo(R.string.overlay_translation_chinese_missing)
        service.answer = { it.callback.fail(ErrorType.UNEXPECTED, message = "Translation failed: 二") }
        assertThat(messageFor("二")).isNull()
        service.answer = { it.callback.fail(ErrorType.COULD_NOT_DETECT_LANGUAGE) }
        assertThat(messageFor("三")).isNull()
        service.answer = {}
        assertThat(messageFor("四")).isEqualTo(R.string.overlay_translation_no_answer)
        app.states.value = TranslatorAppState.UNTRUSTED
        assertThat(messageFor("五")).isEqualTo(R.string.overlay_translation_app_untrusted)
        app.states.value = TranslatorAppState.MISSING
        assertThat(messageFor("六")).isEqualTo(R.string.overlay_translation_app_missing)
    }

    @Test
    fun `the status says what is missing`() = runTest {
        val translation = translation()
        assertThat(translation.status(TranslationTarget.ITALIAN)).isEqualTo(TranslatorStatus.READY)
        service.answer = { it.callback.fail(ErrorType.UNEXPECTED, message = "Language pair zh -> en not installed") }
        assertThat(translation.status(TranslationTarget.ENGLISH)).isEqualTo(TranslatorStatus.CHINESE_MISSING)
        connector.die()
        assertThat(translation.status(TranslationTarget.ITALIAN)).isEqualTo(TranslatorStatus.TARGET_MISSING)
        service.answer = { it.callback.fail(ErrorType.DETECTED_BUT_UNAVAILABLE) }
        assertThat(translation.status(TranslationTarget.ITALIAN)).isEqualTo(TranslatorStatus.CHINESE_MISSING)
        service.answer = {}
        assertThat(translation.status(TranslationTarget.ITALIAN)).isEqualTo(TranslatorStatus.NO_ANSWER)
        app.states.value = TranslatorAppState.UNTRUSTED
        assertThat(translation.status(TranslationTarget.ITALIAN)).isEqualTo(TranslatorStatus.NOT_TRUSTED)
        app.states.value = TranslatorAppState.MISSING
        assertThat(translation.status(TranslationTarget.ITALIAN)).isEqualTo(TranslatorStatus.NOT_INSTALLED)
    }

    @Test
    fun `the status follows the app and the choice, and with translation off nothing is asked`() = runTest {
        val translation = translation()
        val checks = MutableStateFlow(0)
        val seen = mutableListOf<TranslatorStatus?>()
        app.states.value = TranslatorAppState.MISSING
        translation.status(checks).onEach { seen += it }.launchIn(backgroundScope)
        runCurrent()
        assertThat(seen).containsExactly(null, TranslatorStatus.NOT_INSTALLED).inOrder()

        service.answer = { it.callback.fail(ErrorType.DETECTED_BUT_UNAVAILABLE) }
        app.states.value = TranslatorAppState.TRUSTED
        runCurrent()
        assertThat(seen.takeLast(2)).containsExactly(null, TranslatorStatus.CHINESE_MISSING).inOrder()

        // The languages were downloaded meanwhile.
        service.answer = { it.callback.onTranslationResult("Ciao.") }
        checks.value++
        runCurrent()
        assertThat(seen.takeLast(2)).containsExactly(null, TranslatorStatus.READY).inOrder()

        val asked = service.requests.size
        settings.setEnabled(false)
        checks.value++
        runCurrent()
        assertThat(seen.last()).isNull()
        assertThat(service.requests).hasSize(asked)
    }

    @Test
    fun `the block of a whole sentence shows that it is waiting, then the translation`() = runTest {
        val translation = translation()
        service.answer = {}
        val shown = mutableListOf<JsonObject>()
        val text = async { translation.forWholeSentence(string, "我喜欢猫。", Language.CHINESE) { shown += it } }
        runCurrent()
        assertThat(shown.single().text("loading")).isEqualTo("true")

        service.requests.single().callback.onTranslationResult("Mi piacciono i gatti.")
        assertThat(text.await()).isEqualTo("Mi piacciono i gatti.")
        assertThat(shown).hasSize(2)
        assertThat(shown[1].text("text")).isEqualTo("Mi piacciono i gatti.")
        assertThat(shown[1].text("service")).isEqualTo(string(R.string.overlay_translation_source))
        assertThat(shown[1].text("lang")).isEqualTo("it")
    }

    @Test
    fun `the block of a whole sentence says why there is no translation`() = runTest {
        service.answer = { it.callback.fail(ErrorType.DETECTED_BUT_UNAVAILABLE) }
        val shown = mutableListOf<JsonObject>()

        assertThat(translation().forWholeSentence(string, "我喜欢猫。", Language.CHINESE) { shown += it }).isNull()
        assertThat(shown.last().text("error")).isEqualTo(string(R.string.overlay_translation_chinese_missing))
        assertThat(shown.last().keys).containsExactly("error")
    }

    @Test
    fun `without the app a whole sentence has no block and a note no translation`() = runTest {
        app.states.value = TranslatorAppState.MISSING
        val shown = mutableListOf<JsonObject>()

        assertThat(translation().forWholeSentence(string, "我喜欢猫。", Language.CHINESE) { shown += it }).isNull()
        assertThat(translation().forNote("我喜欢猫。", Language.CHINESE, PopupTranslationSession())).isNull()
        assertThat(shown).isEmpty()
        assertThat(connector.connections).isEqualTo(0)
    }

    @Test
    fun `a note gets the translation the screen shows, without asking again`() = runTest {
        val translation = translation()
        translation.forPopup(string, "我喜欢猫。", Language.CHINESE)

        assertThat(translation.forNote("我喜欢猫。", Language.CHINESE, PopupTranslationSession())).isEqualTo("<it> 我喜欢猫。")
        assertThat(service.requests).hasSize(1)
    }

    @Test
    fun `neither the sentence nor the answer nor the error reaches the log`() = runTest {
        val log = LogFile(folder.root)
        AppLog.install(log)
        val translation = translation()
        val secrets = listOf("秘密", "segreto", "guasto")
        val outcomes = listOf<(FakeTranslatorService.Request) -> Unit>(
            { it.callback.onTranslationResult("Un segreto.") },
            { it.callback.fail(ErrorType.DETECTED_BUT_UNAVAILABLE, "guasto", "guasto") },
            { it.callback.fail(ErrorType.UNEXPECTED, message = "Language pair guasto not installed") },
            { it.callback.fail(ErrorType.UNEXPECTED, message = "Translation failed: guasto 秘密") },
            { it.callback.fail(ErrorType.COULD_NOT_DETECT_LANGUAGE, message = "guasto") },
            { throw IllegalStateException("guasto 秘密", IllegalArgumentException("guasto")) },
            {},
        )
        for ((index, outcome) in outcomes.withIndex()) {
            service.answer = outcome
            translation.forPopup(string, "秘密$index。", Language.CHINESE)
            translation.forNote("秘密$index！", Language.CHINESE, PopupTranslationSession())
        }
        connector.onConnect = { null }
        connector.die()
        translation.forPopup(string, "秘密。", Language.CHINESE)

        val lines = ByteArrayOutputStream().also(log::copyTo).toString(Charsets.UTF_8.name())
        // Something was logged, so the check below has something to look at.
        assertThat(lines).contains("TranslatorClient")
        for (secret in secrets) assertThat(lines).doesNotContain(secret)
        assertThat(service.requests).isNotEmpty()
    }

    @Test
    fun `a translation is not in what its answer prints as`() {
        assertThat(TranslatorAnswer.Translated("segreto").toString()).doesNotContain("segreto")
    }
}
