package id.basokanggito.app.data

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.work.*
import id.basokanggito.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

data class HttpResult(val status: Int, val body: JSONObject)
class NotebookHttpClient(private val baseUrl: String, private val token: String, private val onAccessError: (Int, JSONObject) -> Unit = { _, _ -> }) {
    fun upload(operation: JSONObject) = request("/v1/operations?pos=1", operation.toString())
    fun post(path: String, body: JSONObject) = request(path, body.toString())
    // A full page can contain itemized orders. Keep it below the transport response limit.
    fun download(cursor: String) = request("/v1/changes?after=$cursor&limit=8&pos=1")
    fun get(path: String) = request(path)
    private fun request(path: String, body: String? = null): HttpResult {
        val connection = URL(baseUrl + path).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000; connection.readTimeout = 10_000
            connection.instanceFollowRedirects = false
            if (token.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("X-App-Version-Code", BuildConfig.VERSION_CODE.toString())
            connection.setRequestProperty("X-App-Variant", BuildConfig.BUILD_TYPE)
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                connection.requestMethod = "POST"; connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { reader ->
                val value = reader.readText(); if (value.length > 2_000_000) throw IOException("response_too_large"); value
            } ?: throw IOException("empty_response")
            val result = JSONObject(text)
            if (status == 426 && result.optString("error") == "APP_UPDATE_REQUIRED") {
                onAccessError(status, result)
                throw AppUpdateRequired(result.getJSONObject("policy"))
            }
            if (status == 401 || status == 403) onAccessError(status, result)
            return HttpResult(status, result)
        } finally { connection.disconnect() }
    }
}

open class NotebookApplication : Application() {
    val access: DeviceAccess by lazy { DeviceAccess(this) }
    open val backgroundSyncEnabled: Boolean get() = syncConfigured()
    // A single explicit construction point; instrumentation overrides it with an isolated database.
    open val repository: NotebookRepository by lazy {
        NotebookRepository(Room.databaseBuilder(this, NotebookDatabase::class.java, "bookkeeping.db").addMigrations(CustomerMigration, ShoppingCatalogMigration, PosMigration, PosSyncMigration).build()) { scheduleSync(this) }
    }
    override fun onCreate() {
        super.onCreate()
        // A killed process cannot run ViewModel cleanup; these are owned temporary files only.
        java.io.File(cacheDir, "notebook-backup").listFiles()?.filter {
            it.isFile && it.name.startsWith("notebook-") && it.extension in setOf("stage", "bkgbak")
        }?.forEach { it.delete() }
        java.io.File(cacheDir, "apk-updates").listFiles()?.filter {
            it.isFile && it.name.matches(Regex("[a-f0-9-]{36}\\.apk"))
        }?.forEach { it.delete() }
        if (backgroundSyncEnabled) {
            WorkManager.getInstance(this).enqueueUniquePeriodicWork("notebook-periodic", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<NotebookSyncWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
            scheduleSync(this, forceCompatibility = true)
        }
    }
}
fun syncConfigured() = BuildConfig.SYNC_URL.startsWith("https://") || (BuildConfig.DEBUG &&
    (BuildConfig.SYNC_URL == "http://127.0.0.1:3000" || (BuildConfig.BUILD_TYPE == "validation" && BuildConfig.SYNC_URL == "http://127.0.0.1:3001")))
// User edits and unlocks replace pending work. Periodic foreground ticks use KEEP so they never reset retry backoff or chain syncs.
fun scheduleSync(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE, forceCompatibility: Boolean = false) {
    if (!syncConfigured()) return
    if ((context.applicationContext as? NotebookApplication)?.backgroundSyncEnabled == false) return
    WorkManager.getInstance(context).enqueueUniqueWork("notebook-sync", policy,
        OneTimeWorkRequestBuilder<NotebookSyncWorker>()
            .setInputData(workDataOf("requestedAt" to SyncRequests.next(), "forceCompatibility" to forceCompatibility))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS).build())
}
class NotebookSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!syncConfigured()) return@withContext Result.success()
        val app = applicationContext as NotebookApplication
        if (!app.access.usable()) return@withContext Result.success()
        val force = inputData.getBoolean("forceCompatibility", false)
        if (!force && app.repository.updateRequired()) return@withContext Result.success()
        if (app.repository.synchronize(app.access.client(), inputData.getString("requestedAt"), force)) Result.success()
        else if (!app.access.usable() || app.repository.updateRequired()) Result.success() else Result.retry()
    }
}
