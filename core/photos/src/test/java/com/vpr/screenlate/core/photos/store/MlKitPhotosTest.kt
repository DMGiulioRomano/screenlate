package com.vpr.screenlate.core.photos.store

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.geometry.Box
import com.vpr.screenlate.core.ocr.OcrEngineType
import com.vpr.screenlate.core.ocr.OcrEngines
import com.vpr.screenlate.core.ocr.PhotoTile
import com.vpr.screenlate.core.photos.FailedRegion
import com.vpr.screenlate.core.photos.FailureCause
import com.vpr.screenlate.core.photos.PhotoOcrSettings
import java.util.Base64
import org.junit.Test

/**
 * Photos recognized by ML Kit, which the app no longer has. The files were written by the last version that had it, so
 * these tests fail if the names it stored stop being readable, which a round trip through today's code would not show.
 */
class MlKitPhotosTest {

    @Test
    fun `a photo ml kit recognized still opens with its text`() {
        val recognition = RecognitionCodec.decode(Base64.getDecoder().decode(RECOGNITION))!!

        assertThat(recognition.language).isEqualTo(Language.CHINESE)
        assertThat(recognition.settings).isEqualTo(PhotoOcrSettings(OcrEngines.DEVICE, "mlkit"))
        assertThat(recognition.page.engine).isEqualTo(OcrEngineType.ML_KIT)
        val words = recognition.page.paragraphs.single().lines.single().words
        assertThat(words.map { it.text }).containsExactly("你好", "世界").inOrder()
        assertThat(words.map { it.engine }.distinct()).containsExactly(OcrEngineType.ML_KIT)
        assertThat(recognition.failed)
            .containsExactly(FailedRegion(Box(200f, 0f, 400f, 300f), FailureCause.DEVICE))
        assertThat(recognition.tiles.single().tile).isEqualTo(FIRST_TILE)
    }

    @Test
    fun `an attempt ml kit left unfinished still opens`() {
        val attempt = AttemptCodec.decode(Base64.getDecoder().decode(ATTEMPT))!!

        assertThat(attempt.settings.deviceModel).isEqualTo("mlkit")
        assertThat(attempt.results.single().page!!.engine).isEqualTo(OcrEngineType.ML_KIT)
        assertThat(attempt.remaining).containsExactly(PhotoTile(200, 0, 400, 300))
    }

    private companion object {
        val FIRST_TILE = PhotoTile(0, 0, 200, 300)

        const val RECOGNITION =
            "U0xQUgAAAAQAAAACemgAAAAGREVWSUNFAQAAAAVtbGtpdAEAAAAAAAAAKgAAAZAAAAEsAAAABk1MX0tJVAAAAAEBAAAABk1M" +
            "X0tJVAAAAAEAAEEgAABBIAAAQyoAAEJIAAAAAAACAAAABuS9oOWlvQAAAABBIAAAQSAAAEK0AABCSAAAAAAAAkEgAABBIAAA" +
            "QkgAAEJIAABCSAAAQSAAAEK0AABCSAAAAQAAAAZNTF9LSVQAAAAG5LiW55WMAAAAAEK0AABBIAAAQyoAAEJIAAAAAAACQrQA" +
            "AEEgAABDAgAAQkgAAEMCAABBIAAAQyoAAEJIAAABAAAABk1MX0tJVAAAAAFDSAAAAAAAAEPIAABDlgAAAAAABkRFVklDRQAA" +
            "AAEAAAAAAAAAAAAAAMgAAAEsAAAA/FNMUFIAAAAEAAAAAnpoAAAABkRFVklDRQEAAAAFbWxraXQBAAAAAAAAACoAAAGQAAAB" +
            "LAAAAAZNTF9LSVQAAAABAQAAAAZNTF9LSVQAAAABAABBIAAAQSAAAEMqAABCSAAAAAAAAgAAAAbkvaDlpb0AAAAAQSAAAEEg" +
            "AABCtAAAQkgAAAAAAAJBIAAAQSAAAEJIAABCSAAAQkgAAEEgAABCtAAAQkgAAAAAAAAG5LiW55WMAAAAAEK0AABBIAAAQyoA" +
            "AEJIAAAAAAACQrQAAEEgAABDAgAAQkgAAEMCAABBIAAAQyoAAEJIAAAAAAAAAAAAAAAAAAAA9GWPagAAAABz3iA1"

        const val ATTEMPT =
            "U0xQQQAAAAEAB2F0dGVtcHQAAAABAAAAAAAAACoAAAAAAgAAAAAAAAAAAAAAyAAAASwAAADIAAAAAAAAAZAAAAEsAAABX1NM" +
            "UFIAAAAEAAAAAnpoAAAABkRFVklDRQEAAAAFbWxraXQBAAAAAAAAACoAAAGQAAABLAAAAARMRU5TAAAAAAAAAAAAAAABAAAA" +
            "AAAAAAAAAADIAAABLAAAAPxTTFBSAAAABAAAAAJ6aAAAAAZERVZJQ0UBAAAABW1sa2l0AQAAAAAAAAAqAAABkAAAASwAAAAG" +
            "TUxfS0lUAAAAAQEAAAAGTUxfS0lUAAAAAQAAQSAAAEEgAABDKgAAQkgAAAAAAAIAAAAG5L2g5aW9AAAAAEEgAABBIAAAQrQA" +
            "AEJIAAAAAAACQSAAAEEgAABCSAAAQkgAAEJIAABBIAAAQrQAAEJIAAAAAAAABuS4lueVjAAAAABCtAAAQSAAAEMqAABCSAAA" +
            "AAAAAkK0AABBIAAAQwIAAEJIAABDAgAAQSAAAEMqAABCSAAAAAAAAAAAAAAAAAAAAPRlj2oAAAAAXDa3ZgAAAAAuErp6"
    }
}
