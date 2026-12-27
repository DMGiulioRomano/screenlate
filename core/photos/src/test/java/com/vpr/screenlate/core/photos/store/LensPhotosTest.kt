package com.vpr.screenlate.core.photos.store

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.ocr.OcrEngineType
import com.vpr.screenlate.core.ocr.OcrEngines
import com.vpr.screenlate.core.ocr.PhotoTile
import com.vpr.screenlate.core.photos.FailedRegion
import com.vpr.screenlate.core.photos.FailureCause
import com.vpr.screenlate.core.photos.PhotoOcrSettings
import java.util.Base64
import org.junit.Test

/**
 * Photos recognized by Google Lens. Like [MlKitPhotosTest]'s, the files were written by the last version that had it, so
 * these tests fail if the names it stored stop being readable, which a round trip through today's code would not show.
 */
class LensPhotosTest {

    @Test
    fun `a photo lens recognized still opens with its text`() {
        val recognition = RecognitionCodec.decode(Base64.getDecoder().decode(RECOGNITION))!!

        assertThat(recognition.language).isEqualTo(Language.CHINESE)
        assertThat(recognition.settings).isEqualTo(PhotoOcrSettings(OcrEngines.CLOUD))
        assertThat(recognition.page.engine).isEqualTo(OcrEngineType.LENS)
        val words = recognition.page.paragraphs.single().lines.single().words
        assertThat(words.map { it.text }).containsExactly("你好", "世界").inOrder()
        assertThat(words.map { it.engine }.distinct()).containsExactly(OcrEngineType.LENS)
        // The network and the refusal that kept Lens from reading them are causes this version no longer names.
        assertThat(recognition.failed).containsExactly(
            FailedRegion(SECOND_TILE.box, FailureCause.OTHER),
            FailedRegion(THIRD_TILE.box, FailureCause.OTHER),
        ).inOrder()
        assertThat(recognition.tiles.single().tile).isEqualTo(FIRST_TILE)
    }

    @Test
    fun `an attempt lens left unfinished still opens`() {
        val attempt = AttemptCodec.decode(Base64.getDecoder().decode(ATTEMPT))!!

        assertThat(attempt.settings).isEqualTo(PhotoOcrSettings(OcrEngines.BOTH, "ppocrv6-small"))
        assertThat(attempt.results.first().page!!.engine).isEqualTo(OcrEngineType.LENS)
        assertThat(attempt.remaining).containsExactly(SECOND_TILE, THIRD_TILE).inOrder()
    }

    private companion object {
        val FIRST_TILE = PhotoTile(0, 0, 200, 300)
        val SECOND_TILE = PhotoTile(200, 0, 400, 300)
        val THIRD_TILE = PhotoTile(400, 0, 600, 300)

        const val RECOGNITION =
            "U0xQUgAAAAQAAAACemgAAAAFQ0xPVUQAAQAAAZ+aSnoAAAACWAAAASwAAAAETEVOUwAAAAEAAAAAAQAAQSAAAEEgAABDKgAAQkgA" +
            "AAAAAAIAAAAG5L2g5aW9AAAAAEEgAABBIAAAQrQAAEJIAAAAAAACQSAAAEEgAABCSAAAQkgAAEJIAABBIAAAQrQAAEJIAAABAAAA" +
            "BExFTlMAAAAG5LiW55WMAAAAAEK0AABBIAAAQyoAAEJIAAAAAAACQrQAAEEgAABDAgAAQkgAAEMCAABBIAAAQyoAAEJIAAABAAAA" +
            "BExFTlMAAAACQ0gAAAAAAABDyAAAQ5YAAAAAAAdORVRXT1JLQ8gAAAAAAABEFgAAQ5YAAAAAAAdSRUZVU0VEAAAAAQAAAAAAAAAA" +
            "AAAAyAAAASwAAADmU0xQUgAAAAQAAAACemgAAAAFQ0xPVUQAAQAAAZ+aSnoAAAAAyAAAASwAAAAETEVOUwAAAAEAAAAAAQAAQSAA" +
            "AEEgAABDKgAAQkgAAAAAAAIAAAAG5L2g5aW9AAAAAEEgAABBIAAAQrQAAEJIAAAAAAACQSAAAEEgAABCSAAAQkgAAEJIAABBIAAA" +
            "QrQAAEJIAAAAAAAABuS4lueVjAAAAABCtAAAQSAAAEMqAABCSAAAAAAAAkK0AABBIAAAQwIAAEJIAABDAgAAQSAAAEMqAABCSAAA" +
            "AAAAAAAAAAAAAAAAAMQK4Q4AAAAAgm4jjQ=="

        const val ATTEMPT =
            "U0xQQQAAAAEAB2F0dGVtcHQAAAAAAAABn5pKegAAAAAAAwAAAAAAAAAAAAAAyAAAASwAAADIAAAAAAAAAZAAAAEsAAABkAAAAAAA" +
            "AAJYAAABLAAAAXpTTFBSAAAABAAAAAJ6aAAAAARCT1RIAQAAAA1wcG9jcnY2LXNtYWxsAQAAAZ+aSnoAAAACWAAAASwAAAAETEVO" +
            "UwAAAAAAAAABQ0gAAAAAAABDyAAAQ5YAAAAAAAdPRkZMSU5FAAAAAQAAAAAAAAAAAAAAyAAAASwAAAD2U0xQUgAAAAQAAAACemgA" +
            "AAAEQk9USAEAAAANcHBvY3J2Ni1zbWFsbAEAAAGfmkp6AAAAAMgAAAEsAAAABExFTlMAAAABAAAAAAEAAEEgAABBIAAAQyoAAEJI" +
            "AAAAAAACAAAABuS9oOWlvQAAAABBIAAAQSAAAEK0AABCSAAAAAAAAkEgAABBIAAAQkgAAEJIAABCSAAAQSAAAEK0AABCSAAAAAAA" +
            "AAbkuJbnlYwAAAAAQrQAAEEgAABDKgAAQkgAAAAAAAJCtAAAQSAAAEMCAABCSAAAQwIAAEEgAABDKgAAQkgAAAAAAAAAAAAAAAAA" +
            "AAA9n1tjAAAAALcknEUAAAAAMzJJ1Q=="
    }
}
