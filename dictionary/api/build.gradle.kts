import com.vpr.screenlate.buildlogic.CharacterCompositionsTask
import com.vpr.screenlate.buildlogic.DownloadAssetsTask
import com.vpr.screenlate.buildlogic.enableNioDesugaring

plugins {
    alias(libs.plugins.screenlate.android.library)
    alias(libs.plugins.screenlate.hilt)
    alias(libs.plugins.screenlate.room)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.vpr.screenlate.dictionary.api"
}

enableNioDesugaring()

// How Chinese characters are composed (CharacterCompositions.kt); see "Make Me a Hanzi" in NOTICE. For another version
// change the commit and the checksum together.
val characterCompositions = tasks.register<CharacterCompositionsTask>("generateCharacterCompositions") {
    url.set("https://raw.githubusercontent.com/skishore/makemeahanzi/bddc96d41bef78427ed0e034e9f7e31d71fd1b92/dictionary.txt")
    sha256.set("744bb05d5b0742e9ee35c37791f94d56a173349b3367569e7ca11e510364d203")
    script.set(rootProject.layout.projectDirectory.file("fork/character_compositions.py"))
    assetName.set("characters/compositions.tsv")
    cacheDir.set(rootProject.layout.projectDirectory.dir(".gradle/downloads"))
}

// The Chinese dictionaries and recognition models the app carries (BundledFiles.kt); see NOTICE. For another version
// change the address and the checksum together in bundled.json.
val bundledFiles = tasks.register<DownloadAssetsTask>("downloadBundledFiles") {
    manifest.set(layout.projectDirectory.file("src/main/assets/catalog/bundled.json"))
    assetPath.set("bundled")
    cacheDir.set(rootProject.layout.projectDirectory.dir(".gradle/downloads"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(characterCompositions, CharacterCompositionsTask::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(bundledFiles, DownloadAssetsTask::outputDir)
    }
}

dependencies {
    api(project(":core:common"))
    api(libs.kotlinx.serialization.json)
    api(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    testImplementation(libs.mockwebserver)
}

// CatalogFileTest reads the catalog files directly; a changed catalog reruns the tests.
tasks.withType<Test>().configureEach {
    inputs.dir("src/main/assets/catalog").withPathSensitivity(PathSensitivity.RELATIVE)
}
