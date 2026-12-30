package app.momently

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.AfterTest
import kotlin.test.Test
import java.util.Locale
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class MediaDurationTest {
    private val initialLocale = Locale.getDefault()

    @AfterTest fun restoreLocale() { Locale.setDefault(initialLocale) }

    @Test fun standardCompactAndExactShareTheSameMinuteSource() = runComposeUiTest {
        setContent {
            ProvideAppLanguage("en") {
                assertEquals("Unknown duration", mediaDuration(null))
                assertEquals("—", mediaDuration(null, DurationStyle.Compact))
                assertEquals("0 min", mediaDuration(0L))
                assertEquals("1 min", mediaDuration(1L))
                assertEquals("59 min", mediaDuration(59L))
                assertEquals("1.0 hr", mediaDuration(60L))
                assertEquals("1.1 hr", mediaDuration(63L))
                assertEquals("2.8 h", mediaDuration(169L, DurationStyle.Compact))
                assertEquals("2 hr 49 min", mediaDuration(169L, DurationStyle.Exact))
                assertEquals("2 hr", vaultFieldValue("runtimeMinutes", "120"))
                assertEquals("2 hr 1 min", vaultFieldValue("progressMinutes", "121"))
                assertEquals("2 hr 1 min 3.0000001 sec", comparisonTime(72_630_000_001L))
                assertEquals("0.5 sec", comparisonTime(5_000_000L))
            }
            ProvideAppLanguage("zh") {
                assertEquals("时长未知", mediaDuration(null))
                assertEquals("59 分钟", mediaDuration(59L))
                assertEquals("2.8 小时", mediaDuration(169L))
                assertEquals("2 小时 49 分钟", mediaDuration(169L, DurationStyle.Exact))
                assertEquals("2 小时 1 分钟", vaultFieldValue("priorMinutes", "121"))
                assertEquals("2 小时 1 分钟 3.0000001 秒", vaultFieldValue("positionTicks", "72630000001"))
            }
        }
    }
}
