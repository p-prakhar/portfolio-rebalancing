package app.portfolioengine.ui.screens

import app.portfolioengine.ui.components.MissionButton
import app.portfolioengine.model.Quest
import app.portfolioengine.ui.components.LocalFlight
import androidx.compose.foundation.layout.Column
import android.annotation.SuppressLint
import android.net.Uri
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import app.portfolioengine.ui.components.SubScreen
import java.io.File
import org.json.JSONObject
import org.json.JSONTokener

private data class OpenedChart(val chart: ReportChart, val runMarkerAction: (Int) -> Unit)
private val chartId = Regex("portfolio-chart-[0-9]+")

/** Shows an engine report and opens its charts over the existing page, preserving report state. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebScreen(path: String, title: String, scripts: Boolean, onBack: () -> Unit, fragment: String = "", header: @Composable () -> Unit = {}) {
    var opened by remember(path) { mutableStateOf<OpenedChart?>(null) }
    val anchor = if (!scripts && !LocalFlight.current.visible) "classic" else fragment
    val bg = MaterialTheme.colorScheme.background.toArgb()
    val fallbackColor by rememberUpdatedState(MaterialTheme.colorScheme.primary)
    val current = opened
    val back = {
        if (opened != null) opened = null else onBack()
    }
    BackHandler(enabled = current != null, onBack = back)
    val q = if (current != null) Quest.CHARTS else when (File(path).nameWithoutExtension) {
        "validation" -> Quest.WINDOW
        "asset_classes" -> Quest.SCENARIO
        "crash" -> Quest.CRASH
        "check" -> Quest.COST
        "gold" -> Quest.GOLD
        "silver" -> Quest.SILVER
        else -> if (fragment.startsWith("record")) Quest.REPLAY else Quest.CHARTS
    }
    SubScreen(current?.chart?.title ?: title, back, actions = { MissionButton(q) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            header()
            Box(Modifier.weight(1f)) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        val report = File(path).absolutePath
                        WebView(context).apply {
                            setBackgroundColor(bg)
                            settings.javaScriptEnabled = scripts
                            settings.allowFileAccess = true
                            settings.allowContentAccess = false
                            settings.domStorageEnabled = scripts
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            if (scripts) settings.userAgentString += " PortfolioEngineReport"
                            webViewClient = object : WebViewClient() {
                                private fun isReport(view: WebView): Boolean {
                                    val location = view.url?.let(Uri::parse) ?: return false
                                    return location.scheme == "file" && location.path == report
                                }

                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val url = request.url
                                    if (url.scheme != "portfolio-chart") return false
                                    val id = url.pathSegments.singleOrNull()
                                    if (!scripts || !request.isForMainFrame || !request.hasGesture() ||
                                        !isReport(view) || url.host != "open" || id == null || !chartId.matches(id)) return true
                                    val arg = JSONObject.quote(id)
                                    view.evaluateJavascript("window.portfolioChartData?.($arg)") { raw ->
                                        if (!isReport(view)) return@evaluateJavascript
                                        val chart = runCatching {
                                            val json = JSONTokener(raw).nextValue() as? JSONObject
                                            json?.let { ReportChart.read(it, fallbackColor) }
                                        }.getOrNull()
                                        if (chart == null) {
                                            Toast.makeText(context, "Chart data is unavailable", Toast.LENGTH_SHORT).show()
                                            return@evaluateJavascript
                                        }
                                        opened = OpenedChart(chart) { index ->
                                            opened = null
                                            view.post {
                                                if (isReport(view)) view.evaluateJavascript("window.portfolioChartAction?.($arg,$index)", null)
                                            }
                                        }
                                    }
                                    return true
                                }
                            }
                            val url = Uri.fromFile(File(report)).toString()
                            loadUrl(if (anchor.isEmpty()) url else "$url#$anchor")
                        }
                    },
                    update = { view -> view.visibility = if (current == null) View.VISIBLE else View.INVISIBLE },
                    onRelease = { it.destroy() },
                )
                if (current != null) {
                    ReportChartContent(current.chart, current.runMarkerAction)
                }
            }
        }
    }
}
