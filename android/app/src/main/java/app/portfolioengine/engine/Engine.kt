package app.portfolioengine.engine

import android.content.Context
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** What a bridge call returned: the `data` payload, or a message a person can read. */
sealed interface EngineResult {
    data class Ok(val data: Any?) : EngineResult {
        val obj: JSONObject get() = data as? JSONObject ?: JSONObject()
    }

    data class Err(val kind: String, val message: String) : EngineResult
}

/**
 * The Python engine (pe/mobile.py), embedded with Chaquopy.
 *
 * All portfolio calls share a single background thread to order mutations. The read-only model
 * comparison uses separate price files and publishes its own snapshot by atomic replacement.
 */
class Engine(private val context: Context) {
    private val dispatcher = Executors.newSingleThreadExecutor { r -> Thread(r, "engine").apply { priority = Thread.NORM_PRIORITY - 1 } }
        .asCoroutineDispatcher()
    val activity = kotlinx.coroutines.flow.MutableStateFlow("Preparing the engine")
    private var module: PyObject? = null

    val home: File get() = File(context.filesDir, "engine")

    private fun module(): PyObject {
        module?.let { return it }
        activity.value = "Starting the Python runtime"
        if (!Python.isStarted()) Python.start(AndroidPlatform(context.applicationContext))
        val py = Python.getInstance()
        home.mkdirs()
        val env = py.getModule("os").get("environ")!!
        env.callAttr("__setitem__", "PE_HOME", home.absolutePath)
        env.callAttr("__setitem__", "PE_PRICE_SOURCE", "lite")
        // pandas and matplotlib-style libraries want a writable HOME and temp dir
        env.callAttr("__setitem__", "HOME", home.absolutePath)
        env.callAttr("__setitem__", "TMPDIR", context.cacheDir.absolutePath)
        py.getModule("os").callAttr("chdir", home.absolutePath)
        py.getModule("pe.yahoo_lite").callAttr("set_fetcher", HttpFetcher())
        activity.value = "Opening the portfolio engine"
        val m = py.getModule("pe.mobile")
        activity.value = "Preparing local portfolio files"
        val setup = decode(m.callAttr("init", true).toString())
        if (setup is EngineResult.Err) error(setup.message)
        module = m
        return m
    }

    /** Call `pe.mobile.<fn>(*args)` and decode its JSON envelope. Never throws. */
    suspend fun call(fn: String, vararg args: Any?): EngineResult = withContext(dispatcher) {
        try {
            val bridge = module()
            activity.value = when (fn) {
                "status" -> "Reading portfolio settings"
                "check" -> "Running the portfolio check"
                "report", "full_report" -> "Building a report"
                else -> "Loading portfolio data"
            }
            decode(bridge.callAttr(fn, *args).toString())
        } catch (t: Throwable) {
            EngineResult.Err("internal", t.message?.lineSequence()?.lastOrNull { it.isNotBlank() } ?: t.javaClass.simpleName)
        }
    }

    private val comparisons = Mutex()

    suspend fun timeMachine(refresh: Boolean, progress: SimulationProgress): EngineResult = comparisons.withLock {
        try {
            val bridge = withContext(dispatcher) { module() }
            withContext(Dispatchers.IO) {
                decode(bridge.callAttr("time_machine", refresh, progress).toString())
            }
        } catch (e: Exception) {
            EngineResult.Err("internal", e.message?.lineSequence()?.lastOrNull() ?: "Could not run the comparison.")
        }
    }

    companion object {
        fun decode(json: String): EngineResult {
            val o = JSONObject(json)
            return if (o.optBoolean("ok")) {
                EngineResult.Ok(if (o.isNull("data")) null else o.get("data"))
            } else {
                EngineResult.Err(o.optString("kind", "internal"), o.optString("error", "Something went wrong."))
            }
        }
    }
}

// Called by Chaquopy on the comparison thread. Only update thread-safe state here.
class SimulationProgress(
    private val result: (String, Double, Double) -> Unit,
    private val listener: (String, Int, Int) -> Unit,
) {
    fun sample(name: String, annual: Double, fall: Double) = result(name, annual, fall)
    fun update(label: String, done: Int, total: Int) = listener(label, done, total)
}
