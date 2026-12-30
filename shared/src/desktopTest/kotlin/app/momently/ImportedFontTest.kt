package app.momently

import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.FontLoadResult
import kotlin.test.*

class ImportedFontTest {
    private fun fixture(style: String) = requireNotNull(
        javaClass.getResourceAsStream("/composeResources/app.momently.resources/font/schibsted_$style.ttf"),
    ).use { it.readBytes() }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun sameNameReplacementsUseSeparateComposeAliasesAndRetainTheirOwnBytes() = runComposeUiTest {
        lateinit var resolver: FontFamily.Resolver
        setContent { resolver = LocalFontFamilyResolver.current }
        runOnIdle {
            fun resolve(style: String): FontLoadResult {
                val data = fixture(style)
                val family = importedFontFamily(data)
                data.fill(0)
                return assertIs<FontLoadResult>(
                    resolver.resolve(family, FontWeight.Normal, FontStyle.Normal, FontSynthesis.None).value,
                )
            }
            val semi = resolve("semibold")
            val bold = resolve("bold")
            assertNotEquals(semi.aliases, bold.aliases)
            assertEquals(semi.aliases, resolve("semibold").aliases)
            assertEquals(600, assertNotNull(semi.typeface).fontStyle.weight.value)
            assertEquals(700, assertNotNull(bold.typeface).fontStyle.weight.value)
        }
    }

    @Test
    fun rejectsOtherContainersTruncatedDirectoriesAndDamagedPayloads() {
        val valid = fixture("bold")
        fun reject(bytes: ByteArray) {
            assertFailsWith<IllegalArgumentException> { importedFontFamily(bytes) }
        }
        reject(byteArrayOf())
        reject(ByteArray(MAX_FONT_BYTES + 1))
        reject(valid.copyOf(12))
        reject(valid.copyOf(valid.size - 4))
        for (signature in listOf("ttcf", "wOFF", "wOF2", "true", "OTTO")) {
            reject(valid.copyOf().also { signature.encodeToByteArray().copyInto(it) })
        }
        reject(valid.copyOf().apply { fill(0x7f, 20, 24) })
        reject(valid.copyOf().apply { fill(-1, 24, 28) })
        reject(valid.copyOf().apply { copyInto(this, 28, 12, 16) })
        reject(valid.copyOf().apply { this[size / 2] = (this[size / 2].toInt() xor 1).toByte() })
    }
}
