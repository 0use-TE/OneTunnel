// SPDX-License-Identifier: GPL-3.0-or-later
package dev.dsh.onetunnel

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.Locale
import java.text.DateFormat

internal fun routeLabel(exit: String) = when (exit) {
    "Direct", "Compatible" -> "直连"
    "WireGuard" -> "WG"
    "Tailscale" -> "TS"
    "Reject", "RejectDrop" -> "拒绝"
    "", "Unknown" -> "未知"
    else -> "代理"
}

internal fun trafficSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    var value = bytes.toDouble()
    for (unit in listOf("KB", "MB", "GB", "TB")) {
        value /= 1024
        if (value < 1024 || unit == "TB") return String.format(Locale.ROOT, "%.1f %s", value, unit)
    }
    return "$bytes B"
}

private class FlowRow(j: JSONObject) {
    val id = j.getString("ID")
    val target = j.getString("Target")
    val ip = j.getString("IP")
    val source = j.getString("Source")
    val protocol = j.getString("Network").uppercase()
    val rule = j.getString("Rule")
    val path = j.getString("Path")
    val exit = j.getString("Exit")
    val kind = routeLabel(exit)
    val start = j.getLong("Start")
    val end = j.getLong("End")
    val bytes = j.getLong("Up") + j.getLong("Down")
    val traffic = "↑ ${trafficSize(j.getLong("Up"))}    ↓ ${trafficSize(j.getLong("Down"))}"
    val search = "$target $ip $source $protocol $rule $path $exit $kind"
    fun duration(now: Long): String {
        val s = ((end.takeIf { it > 0 } ?: now) - start).coerceAtLeast(0) / 1000
        return if (s < 60) "${s}秒" else "${s / 60}分 ${s % 60}秒"
    }
}

private class TrafficSnapshot(j: JSONObject) {
    val rows = j.optJSONArray("rows")?.let { a -> List(a.length()) { FlowRow(a.getJSONObject(it)) } }.orEmpty()
    val total = j.optInt("total")
    val generation = j.optString("generation")
    val error = j.optString("error")
    val rates = "↑ ${trafficSize(j.optLong("up"))}/s    ↓ ${trafficSize(j.optLong("down"))}/s"
}

@Composable
internal fun ActivityPage(core: CoreControl, running: Boolean, foreground: Boolean) {
    var history by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("全部") }
    var bySize by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val ready = running && foreground && core.connected && !core.updating
    DisposableEffect(core) { onDispose { core.clearTraffic() } }
    LaunchedEffect(ready, history) {
        core.clearTraffic()
        while (ready) {
            core.refreshTraffic(history)
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val raw = core.traffic
    var snapshot by remember(history, ready) { mutableStateOf<TrafficSnapshot?>(null) }
    LaunchedEffect(raw, history, ready) {
        snapshot = if (!ready || raw == null) null else withContext(Dispatchers.Default) {
            runCatching { TrafficSnapshot(JSONObject(raw)) }.getOrNull()
        }
    }
    val state = snapshot.takeIf { ready && raw != null }
    val rows = state?.rows.orEmpty()
    val shown = remember(rows, filter, query, bySize) {
        val result = rows.filter { (filter == "全部" || it.kind == filter) && it.search.contains(query.trim(), true) }
        if (bySize) result.sortedByDescending { it.bytes } else result
    }
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    Column(Modifier.widthIn(max = 820.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            listOf("活跃", "最近结束").forEachIndexed { index, title ->
                val active = history == (index == 1)
                TextButton(onClick = { if (!active) { history = !history; filter = "全部"; core.clearTraffic() } }) {
                    Text(if (active) "$title  ${state?.total ?: 0}" else title,
                        color = if (active) colors.primary else colors.onSurfaceVariant,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { bySize = !bySize }) { Text(if (bySize) "流量 ↓" else "时间 ↓") }
        }
        OutlinedTextField(query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("搜索域名、IP、节点或规则") }, shape = RoundedCornerShape(18.dp),
            trailingIcon = { if (query.isNotEmpty()) TextButton({ query = "" }) { Text("清空") } })
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val counts = rows.groupingBy { it.kind }.eachCount()
            (listOf("全部", "代理", "直连", "WG", "TS") + counts.keys + filter).distinct().forEach { name ->
                val count = if (name == "全部") rows.size else counts[name] ?: 0
                FilterChip(filter == name, { filter = name }, label = { Text("$name  $count") })
            }
        }
        Text(if (history) "最近 200 条 · 仅保存在本次连接的内存中" else state?.rates.orEmpty(),
            Modifier.padding(bottom = 10.dp), color = colors.primary, style = MaterialTheme.typography.labelLarge)
        if (core.trafficError.isNotEmpty()) Note(core.trafficError, true)
        if (state != null && state.total > rows.size) Note("连接较多，仅显示最新 ${rows.size} 条")
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(when {
                    !running -> "开启 OneTunnel 后，可在这里查看流量走向。"
                    state == null -> if (raw == null) "正在连接核心…" else "读取连接失败"
                    state.error.isNotEmpty() -> state.error
                    rows.isNotEmpty() -> "没有匹配的连接"
                    history -> "暂无已结束的连接"
                    else -> "暂无活跃连接，短请求可在「最近结束」查看。"
                }, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(shown, key = { it.id }) { row ->
                val tint = when (row.kind) {
                    "直连" -> Color(0xff198764)
                    "代理" -> colors.primary
                    "WG" -> Color(0xff9968db)
                    "TS" -> Color(0xffc37a21)
                    else -> colors.onSurfaceVariant
                }
                Surface(onClick = { selected = row.id }, shape = RoundedCornerShape(16.dp), color = colors.surface) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(row.target, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                            Surface(color = tint.copy(alpha = .14f), shape = RoundedCornerShape(8.dp)) {
                                Text(row.kind, Modifier.padding(horizontal = 9.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        Text("${row.protocol}  ·  ${row.path.ifBlank { "未知出口" }}", color = colors.primary,
                            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(row.rule.ifBlank { "未提供规则" }, style = small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(row.traffic, style = small, color = colors.onSurfaceVariant)
                            Text(row.duration(now), style = small)
                        }
                    }
                }
            }
        }
    }
    val row = rows.find { it.id == selected }
    if (selected != null) AlertDialog(onDismissRequest = { selected = null }, title = { Text("连接详情") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (row == null) Text("连接已结束或不在当前列表中。")
            else {
                Text(row.target, fontWeight = FontWeight.Bold)
                Text("${row.protocol} · ${row.kind}  ${row.exit}")
                Text("目标 IP    ${row.ip.ifBlank { "核心未提供" }}")
                Text("来源    ${row.source}")
                Text("命中规则    ${row.rule.ifBlank { "未知" }}")
                Text("出口链路    ${row.path.ifBlank { "未知" }}")
                Text("开始    ${DateFormat.getTimeInstance().format(java.util.Date(row.start))} · ${row.duration(now)}")
                Text(row.traffic)
            }
        } },
        confirmButton = { TextButton({ selected = null }) { Text("关闭") } },
        dismissButton = { if (!history && row != null && state != null) TextButton({
            core.disconnectFlow(row.id, state.generation); selected = null
        }) { Text("断开连接", color = colors.error) } })
}
