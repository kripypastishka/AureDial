package dev.auredial.app

import android.content.Context
import android.os.SystemClock
import android.util.AtomicFile
import dev.auredial.domain.FtcSnapshot
import dev.auredial.domain.isFtcNumber
import dev.auredial.domain.readFtcSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URL
import java.time.LocalDate
import java.time.ZoneOffset
import javax.net.ssl.HttpsURLConnection

internal const val FTC_LISTING_URL = "https://www.ftc.gov/policy-notices/open-government/data-sets/do-not-call-data"

internal data class FtcStatus(
    val ready: Boolean = false,
    val enabled: Boolean = false,
    val published: LocalDate? = null,
    val size: Int = 0,
    val syncing: Boolean = false,
    val failed: Boolean = false,
)

/** Downloads only public files. Incoming calls read the device cache from an IO dispatcher. */
internal object FtcSpamStore {
    private data class Cache(val snapshot: FtcSnapshot, val downloadedAt: Long)

    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(FtcStatus())
    val status = mutable.asStateFlow()
    private var cache: Cache? = null
    private var lastAttempt: Long? = null

    fun enable(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        scope.launch {
            val saved = synchronized(lock) {
                load(app)
                val before = mutable.value
                val ok = preferences(app).edit().putBoolean("enabled", enabled).commit()
                mutable.value = if (ok) before.copy(enabled = enabled, failed = false) else before.copy(failed = true)
                ok
            }
            if (saved && enabled) refresh(app, force = true)
        }
    }

    fun refresh(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        scope.launch {
            val started = synchronized(lock) {
                load(app)
                val before = mutable.value
                val now = SystemClock.elapsedRealtime()
                val downloaded = cache?.downloadedAt
                val wallClock = System.currentTimeMillis()
                val due = downloaded == null || downloaded !in (wallClock - UPDATE_INTERVAL_MS)..wallClock
                val throttled = lastAttempt?.let { now - it < RETRY_INTERVAL_MS } ?: false
                if (!before.enabled || before.syncing || (!force && (!due || throttled))) {
                    false
                } else {
                    lastAttempt = now
                    mutable.value = before.copy(syncing = true, failed = false)
                    true
                }
            }
            if (!started) return@launch
            val result = runCatching {
                val deadline = SystemClock.elapsedRealtime() + DOWNLOAD_BUDGET_MS
                val index = download(FTC_LISTING_URL, 4 * MIB, deadline).toString(Charsets.UTF_8)
                val snapshot = readFtcSnapshot(index, today()) { day ->
                    val url = "https://www.ftc.gov/sites/default/files/DNC_Complaint_Numbers_$day.csv"
                    download(url, 6 * MIB, deadline).inputStream().reader(Charsets.UTF_8)
                }
                Cache(snapshot, System.currentTimeMillis())
            }
            synchronized(lock) {
                val current = mutable.value
                if (!current.enabled) {
                    mutable.value = current.copy(syncing = false)
                } else {
                    val saved = result.getOrNull()?.let { latest ->
                        val previous = cache
                        latest.takeIf {
                            it.snapshot.numbers.size <= MAX_CACHE_NUMBERS &&
                                (previous == null || !previous.snapshot.isFresh(today()) ||
                                    !it.snapshot.published.isBefore(previous.snapshot.published))
                        }?.let { runCatching { write(app, it); cache = it }.isSuccess }
                    } == true
                    mutable.value = current.copy(
                        published = cache?.snapshot?.published, size = cache?.snapshot?.numbers?.size ?: 0,
                        syncing = false, failed = !saved,
                    )
                }
            }
        }
    }

    fun warns(context: Context, raw: String): Boolean {
        val snapshot = synchronized(lock) {
            load(context)
            cache?.snapshot?.takeIf { mutable.value.enabled && it.isFresh(today()) }
        } ?: return false
        val number = normalizeRuleNumber(context, raw)
        if (number == null || number !in snapshot.numbers) return false
        return mutable.value.enabled && snapshot.warns(number, RuleStore(context).read(), today())
    }

    fun today(): LocalDate = LocalDate.now(ZoneOffset.UTC)

    private fun preferences(context: Context) = context.getSharedPreferences("ftc_spam", Context.MODE_PRIVATE)
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "ftc-spam-v1"))

    private fun load(context: Context) {
        if (mutable.value.ready) return
        val enabled = preferences(context).getBoolean("enabled", false)
        cache = runCatching {
            file(context).openRead().bufferedReader(Charsets.US_ASCII).use { reader ->
                val published = LocalDate.parse(reader.readLine())
                val downloadedAt = reader.readLine().toLong()
                val size = reader.readLine().toInt()
                require(size in 0..MAX_CACHE_NUMBERS)
                val numbers = buildSet {
                    repeat(size) {
                        val number = reader.readLine()
                        require(number != null && isFtcNumber(number) && add(number))
                    }
                }
                require(reader.readLine() == null)
                Cache(FtcSnapshot(published, numbers), downloadedAt)
            }
        }.getOrNull()
        mutable.value = FtcStatus(true, enabled, cache?.snapshot?.published, cache?.snapshot?.numbers?.size ?: 0)
    }

    private fun write(context: Context, latest: Cache) {
        val content = buildString {
            appendLine(latest.snapshot.published)
            appendLine(latest.downloadedAt)
            appendLine(latest.snapshot.numbers.size)
            latest.snapshot.numbers.sorted().forEach { appendLine(it) }
        }
        val file = file(context)
        val out = file.startWrite()
        try {
            out.write(content.toByteArray(Charsets.US_ASCII))
            file.finishWrite(out)
        } catch (failure: IOException) {
            file.failWrite(out)
            throw failure
        }
    }

    private fun download(url: String, maxBytes: Int, deadline: Long): ByteArray {
        fun checkBudget() {
            if (!mutable.value.enabled || SystemClock.elapsedRealtime() >= deadline) {
                throw IOException("FTC download stopped")
            }
        }
        checkBudget()
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 6_000
            connection.readTimeout = 6_000
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", "AureDial")
            if (connection.responseCode != 200 || connection.contentLengthLong > maxBytes) {
                throw IOException("FTC returned an unavailable or oversized file")
            }
            connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    checkBudget()
                    val count = input.read(buffer)
                    if (count < 0) return output.toByteArray()
                    if (output.size() + count > maxBytes) throw IOException("FTC file exceeded the size limit")
                    output.write(buffer, 0, count)
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private const val MIB = 1024 * 1024
    private const val MAX_CACHE_NUMBERS = 16_000
    private const val UPDATE_INTERVAL_MS = 24 * 60 * 60 * 1_000L
    private const val RETRY_INTERVAL_MS = 15 * 60 * 1_000L
    private const val DOWNLOAD_BUDGET_MS = 28_000L
}
