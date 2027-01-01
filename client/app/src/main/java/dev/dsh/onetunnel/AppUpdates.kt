// SPDX-License-Identifier: GPL-3.0-or-later
package dev.dsh.onetunnel

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

private const val repo = "0use-TE/OneTunnel"
private const val day = 86400000L
internal fun newerVersion(candidate: String, installed: String): Boolean {
    fun parts(value: String): List<Int>? {
        val match = Regex("""(\d{1,6})\.(\d{1,6})\.(\d{1,6})(-alpha)?""").matchEntire(value) ?: return null
        return match.groupValues.drop(1).take(3).map(String::toInt) + if (value.endsWith("-alpha")) 0 else 1
    }
    val a = parts(candidate) ?: return false
    val b = parts(installed) ?: return false
    return a.indices.firstOrNull { a[it] != b[it] }?.let { a[it] > b[it] } ?: false
}

internal data class AppRelease(val version: String, val notes: String, val url: String, val digest: String, val size: Long)

private fun <T> github(url: String, read: (InputStream) -> T): T {
    var endpoint = URL(url)
    repeat(5) {
        require(endpoint.protocol == "https" && endpoint.host in setOf("api.github.com", "github.com",
            "release-assets.githubusercontent.com", "objects.githubusercontent.com"))
        val connection = endpoint.openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 12000
            connection.readTimeout = 30000
            connection.setRequestProperty("User-Agent", "OneTunnel/" + BuildConfig.VERSION_NAME)
            when (connection.responseCode) {
                200 -> return connection.inputStream.use(read)
                301, 302, 303, 307, 308 -> endpoint = URL(endpoint, connection.getHeaderField("Location"))
                else -> error("GitHub HTTP ${connection.responseCode}")
            }
        } finally { connection.disconnect() }
    }
    error("redirect")
}

private fun findRelease(alpha: Boolean): AppRelease? {
    val endpoint = if (alpha) "?per_page=30" else "/latest"
    val text = github("https://api.github.com/repos/$repo/releases$endpoint") { input ->
        val chars = CharArray(if (alpha) 2_000_000 else 256_000)
        val reader = input.bufferedReader()
        var length = 0
        while (length < chars.size) {
            val n = reader.read(chars, length, chars.size - length)
            if (n < 0) break
            length += n
        }
        String(chars, 0, length)
    }
    return selectRelease(text, alpha, BuildConfig.VERSION_NAME)
}

internal fun selectRelease(text: String, alpha: Boolean, installed: String): AppRelease? {
    val releases = if (alpha) JSONArray(text) else JSONArray().put(JSONObject(text))
    var best: AppRelease? = null
    for (index in 0 until releases.length()) {
        val item = releases.getJSONObject(index)
        val tag = item.getString("tag_name")
        val version = tag.removePrefix("v")
        if (item.optBoolean("draft") || (!alpha && (item.optBoolean("prerelease") || version.endsWith("-alpha"))) ||
            !newerVersion(version, best?.version ?: installed)) continue
        if (tag != "v$version") continue
        val assets = item.getJSONArray("assets")
        val name = "OneTunnel-$version-arm64.apk"
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.optString("name") == name } ?: continue
        val url = apk.getString("browser_download_url")
        require(url == "https://github.com/$repo/releases/download/$tag/$name")
        val digest = apk.getString("digest").removePrefix("sha256:")
        require(digest.matches(Regex("[a-f0-9]{64}")))
        val size = apk.getLong("size")
        require(size in 1..150_000_000L)
        best = AppRelease(version, item.optString("body").take(5000), url, digest, size)
    }
    return best
}

@Suppress("DEPRECATION")
private fun verifyPackage(activity: Activity, file: File, release: AppRelease) {
    val pm = activity.packageManager
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val candidate = requireNotNull(pm.getPackageArchiveInfo(file.path, flags))
    val current = pm.getPackageInfo(activity.packageName, flags)
    fun signer(info: PackageInfo) = if (Build.VERSION.SDK_INT >= 28)
        requireNotNull(info.signingInfo).apkContentsSigners.single() else info.signatures!!.single()
    require(candidate.packageName == activity.packageName && candidate.versionName == release.version &&
        candidate.versionCode > current.versionCode && signer(candidate) == signer(current))
}

internal class AppUpdates(private val activity: Activity) {
    private val prefs = activity.getSharedPreferences("updates", 0)
    var automatic by mutableStateOf(prefs.getBoolean("auto", true))
    var alpha by mutableStateOf(prefs.getBoolean("alpha", false))
    var available by mutableStateOf<AppRelease?>(null)
    var prompt by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var status by mutableStateOf("")
    var progress by mutableIntStateOf(0)
    private val folder get() = File(activity.cacheDir, "updates")
    private fun apk(r: AppRelease) = File(folder, r.digest + ".apk")

    fun save() {
        prefs.edit().putBoolean("auto", automatic).putBoolean("alpha", alpha).remove("checked").apply()
        available = null
        status = ""
    }

    private var lastAttempt = 0L

    suspend fun check(manual: Boolean) {
        if (!manual && System.currentTimeMillis() - lastAttempt in 0 until 300_000L) return
        if (busy || (!manual && (!automatic || System.currentTimeMillis() - prefs.getLong("checked", 0) in 0 until day))) return
        busy = true
        lastAttempt = System.currentTimeMillis()
        status = "正在检查 GitHub Releases…"
        try {
            val result = withContext(Dispatchers.IO) { findRelease(alpha) }
            prefs.edit().putLong("checked", System.currentTimeMillis()).apply()
            available = result
            prompt = result != null
            status = if (result == null) "已是最新版本" else "发现新版本 ${result.version}"
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { status = "检查失败，请确认能访问 GitHub 后重试。" }
        finally { busy = false }
    }

    suspend fun install(r: AppRelease) {
        if (busy) return
        if (!activity.packageManager.canRequestPackageInstalls()) {
            status = "请允许 OneTunnel 安装应用，再返回点击下载更新。"
            runCatching { activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}"))) }
            return
        }
        busy = true
        progress = 0
        status = "正在下载并验证更新…"
        try {
            val file = withContext(Dispatchers.IO) {
                require(r.size in 1..150_000_000L)
                folder.mkdirs()
                val file = apk(r)
                folder.listFiles()?.filter { it != file }?.forEach { it.delete() }
                if (file.length() != r.size) {
                    val temp = File.createTempFile("update", ".part", folder)
                    try {
                        github(r.url) { input ->
                            temp.outputStream().use { out ->
                                val buffer = ByteArray(65536)
                                var count = 0L
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    count += n
                                    require(count <= r.size)
                                    out.write(buffer, 0, n)
                                    progress = (count * 100 / r.size).toInt()
                                }
                                require(count == r.size)
                            }
                        }
                        check(temp.renameTo(file))
                    } finally { temp.delete() }
                }
                val digest = MessageDigest.getInstance("SHA-256")
                file.inputStream().use { input ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        digest.update(buffer, 0, n)
                    }
                }
                if (digest.digest().joinToString("") { "%02x".format(it) } != r.digest) {
                    file.delete()
                    error("digest")
                }
                verifyPackage(activity, file, r)
                file
            }
            val uri = FileProvider.getUriForFile(activity, activity.packageName + ".updates", file)
            activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            status = "已验证安装包，请在系统界面确认安装。"
            prompt = false
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { status = "下载、校验或启动安装失败，请重试。" }
        finally { busy = false }
    }
}

@Composable internal fun UpdateSettings(u: AppUpdates) {
    val scope = rememberCoroutineScope()
    Panel {
        Text("OneTunnel  ${BuildConfig.VERSION_NAME}  ·  ARM64")
        ToggleRow("每天打开时检查更新", u.automatic, !u.busy) { u.automatic = it; u.save() }
        ToggleRow("接收 Alpha 预览版", u.alpha, !u.busy) { u.alpha = it; u.save() }
        if (u.status.isNotBlank()) Note(u.status)
        Row {
            TextButton({ scope.launch { u.check(true) } }, enabled = !u.busy) { Text("检查更新") }
            if (u.available != null) Button({ u.prompt = true }) { Text("查看更新") }
        }
    }
}

@Composable internal fun UpdatePrompt(u: AppUpdates, foreground: Boolean) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(foreground) { if (foreground) scope.launch { u.check(false) } }
    val release = u.available ?: return
    if (u.prompt) AlertDialog(onDismissRequest = { if (!u.busy) u.prompt = false },
        title = { Text("OneTunnel ${release.version}") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(release.notes, Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()))
            Text("ARM64 · ${trafficSize(release.size)}", style = MaterialTheme.typography.labelLarge)
            Note(if (u.busy) "${u.status}  ${u.progress}%" else u.status)
            if (u.busy) LinearProgressIndicator(progress = { u.progress / 100f })
        } },
        confirmButton = { Button({ scope.launch { u.install(release) } }, enabled = !u.busy) { Text("下载更新") } },
        dismissButton = { TextButton({ u.prompt = false }, enabled = !u.busy) { Text("稍后") } })
}
