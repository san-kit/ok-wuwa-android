package com.okww.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.okww.android.BuildConfig

private data class Credit(val name: String, val license: String, val url: String, val note: String)

private val credits = listOf(
    Credit(
        "ok-wuthering-waves", "AGPL-3.0", "https://github.com/ok-oldking/ok-wuthering-waves",
        "The PC automation tool this app is derived from (tasks, templates, task icons, logic).",
    ),
    Credit(
        "ok-script", "Apache-2.0 with Commons Clause", "https://github.com/ok-oldking/ok-script",
        "Automation framework whose concepts and code the engine is built on.",
    ),
    Credit(
        "scrcpy", "Apache-2.0", "https://github.com/Genymobile/scrcpy",
        "Techniques for screen capture and input injection from a shell/root process.",
    ),
    Credit("OpenCV", "Apache-2.0", "https://opencv.org", "Image processing and template matching."),
    Credit("ONNX Runtime", "MIT", "https://github.com/microsoft/onnxruntime", "Neural network inference."),
    Credit("PaddleOCR models", "Apache-2.0", "https://github.com/PaddlePaddle/PaddleOCR", "Text recognition models."),
    Credit("Mozilla Rhino", "MPL-2.0", "https://github.com/mozilla/rhino", "JavaScript engine for custom Script tasks."),
    Credit("Material Symbols", "Apache-2.0", "https://github.com/google/material-design-icons", "Interface icons."),
    Credit(
        "AndroidX, Jetpack Compose, Kotlin, kotlinx.coroutines, kotlinx.serialization", "Apache-2.0",
        "https://developer.android.com/jetpack", "UI toolkit and libraries.",
    ),
)

/** Where this app's source and releases are published (AGPL-3.0: users can get the source). */
private const val SOURCE_URL = "https://github.com/san-kit/ok-wuwa-android"

@Composable
fun AboutScreen() {
    val linkStyle = TextLinkStyles(
        SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline),
    )
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard("OK-WUWA", modifier = Modifier.widthIn(max = 720.dp)) {
            KeyValueRow("Version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            KeyValueRow("Build", BuildConfig.BUILD_TYPE)
            Text(
                "An unofficial Android port of ok-wuthering-waves: a root engine captures the screen, recognizes " +
                    "the game UI and injects touches; this app controls it. Not affiliated with Kuro Games.",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                buildAnnotatedString {
                    append("This app is free software licensed under the ")
                    withLink(LinkAnnotation.Url("https://www.gnu.org/licenses/agpl-3.0.html", linkStyle)) {
                        append("GNU Affero General Public License v3.0")
                    }
                    append(", as it is derived from ok-wuthering-waves (AGPL-3.0). It comes with ABSOLUTELY NO WARRANTY.")
                },
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                buildAnnotatedString {
                    append("Source code, releases and issues: ")
                    withLink(LinkAnnotation.Url(SOURCE_URL, linkStyle)) { append(SOURCE_URL.removePrefix("https://")) }
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        SectionCard("Open-source credits", modifier = Modifier.widthIn(max = 720.dp)) {
            credits.forEach { c ->
                Column {
                    Text(
                        buildAnnotatedString {
                            withLink(LinkAnnotation.Url(c.url, linkStyle)) { append(c.name) }
                            append("  ·  ${c.license}")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(c.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
