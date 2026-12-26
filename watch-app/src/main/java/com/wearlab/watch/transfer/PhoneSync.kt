package com.wearlab.watch.transfer

import android.content.Context
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.wearlab.common.TransferProtocol
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.wearlab.watch.daily.DailyPrefs
import com.wearlab.watch.daily.DailyStore
import com.wearlab.watch.storage.SessionStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** One state per session, stored beside (never inside) the immutable raw files. */
enum class TransferStatus { PENDING, ACKNOWLEDGED, FAILED }

data class SyncResult(val sent: Int, val acknowledged: Int, val failed: Int, val message: String)

/**
 * Watch side of the transfer (M12/M13). Sessions still RUNNING are skipped; a recorded session is never deleted
 * from the watch (everyday segments are, see [DailyStore.prune]) - a session becomes ACKNOWLEDGED only when the phone reports that every file's
 * SHA-256, recomputed from the bytes it received, matches the one announced here.
 */
object PhoneSync {
    private val wants = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()
    private val acks = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()

    internal fun dispatch(ev: MessageEvent) {
        val j = runCatching { JSONObject(String(ev.data)) }.getOrNull() ?: return
        val id = j.optString("session_id")
        when (ev.path) {
            TransferProtocol.WANT -> wants[id]?.complete(j)
            TransferProtocol.ACK -> acks[id]?.complete(j)
        }
    }

    fun statusOf(dir: File): TransferStatus = runCatching {
        TransferStatus.valueOf(JSONObject(File(dir, "transfer_state.json").readText()).getString("status"))
    }.getOrDefault(TransferStatus.PENDING)

    suspend fun syncAll(context: Context, store: SessionStore, active: String?, onProgress: (String) -> Unit): SyncResult = withContext(Dispatchers.IO) {
        val nodes = Wearable.getNodeClient(context).connectedNodes.await()
        val node = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull()
            ?: return@withContext SyncResult(0, 0, 0, "phone not connected")
        val pending = store.root.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }.filter { d ->
            val status = runCatching { JSONObject(File(d, "manifest.json").readText()).getString("status") }.getOrDefault("RUNNING")
            d.name != active && status != "RUNNING" && statusOf(d) != TransferStatus.ACKNOWLEDGED
        }
        var ok = 0
        var bad = 0
        for ((i, d) in pending.withIndex()) {
            onProgress("${i + 1}/${pending.size} ${d.name.takeLast(14)}")
            val st = runCatching { syncOne(context, d, node.id) }.getOrElse { e ->
                writeState(d, TransferStatus.FAILED, node.displayName, emptyList(), listOf(e.message ?: e.toString())); false
            }
            if (st) ok++ else bad++
        }
        SyncResult(pending.size, ok, bad, if (pending.isEmpty()) "nothing to send" else "$ok verified, $bad failed (${node.displayName})")
    }

    suspend fun answer(context: Context, node: String, j: JSONObject) { runCatching { Wearable.getMessageClient(context).sendMessage(node, TransferProtocol.PULLED, j.toString().toByteArray()).await() } }

    /** Everyday segments: each closed file is offered until the phone has confirmed it. */
    suspend fun syncDaily(context: Context, store: DailyStore): Int = withContext(Dispatchers.IO) {
        val nodes = Wearable.getNodeClient(context).connectedNodes.await()
        val node = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull() ?: error("phone not connected")
        var n = 0
        for (d in store.days()) store.pending(d).takeIf { it.isNotEmpty() }?.let { files ->
            val ok = exchange(context, d.name, files, node.id).first
            store.markAcked(d, ok); n += ok.size
        }
        n
    }

    private suspend fun syncOne(context: Context, dir: File, nodeId: String): Boolean {
        val files = dir.listFiles { f -> f.isFile && !f.name.endsWith(".tmp") && f.name != "transfer_state.json" }.orEmpty().sortedBy { it.name }
        val (verified, failed) = exchange(context, dir.name, files, nodeId)
        val all = failed.isEmpty() && verified.toSet() == files.map { it.name }.toSet()
        writeState(dir, if (all) TransferStatus.ACKNOWLEDGED else TransferStatus.FAILED, nodeId, verified, failed)
        return all
    }

    /** OFFER, send what is wanted, wait for the ACK; returns the names the phone verified and the ones it rejected. */
    private suspend fun exchange(context: Context, session: String, files: List<File>, nodeId: String): Pair<List<String>, List<String>> {
        val entries = files.map { TransferProtocol.FileEntry(it.name, it.length(), TransferProtocol.sha256(it)) }
        val wantFut = CompletableDeferred<JSONObject>().also { wants[session] = it }
        val ackFut = CompletableDeferred<JSONObject>().also { acks[session] = it }
        try {
            val msgs = Wearable.getMessageClient(context)
            msgs.sendMessage(nodeId, TransferProtocol.OFFER, TransferProtocol.offerJson(session, entries)).await()
            val want = TransferProtocol.names(withTimeout(20_000) { wantFut.await() }, "files")
            val channels = Wearable.getChannelClient(context)
            for (name in want) {
                val f = files.first { it.name == name }
                val ch = channels.openChannel(nodeId, TransferProtocol.filePath(session, name)).await()
                // gzip on the wire (CSV shrinks ~5x over the slow Bluetooth link); checksums stay on the original bytes
                channels.getOutputStream(ch).await().let { java.util.zip.GZIPOutputStream(it, 64 * 1024) }.use { out ->
                    f.inputStream().use { it.copyTo(out, 64 * 1024) }
                }
                channels.close(ch).await()
            }
            val ack = withTimeout(60_000) { ackFut.await() }
            return TransferProtocol.names(ack, "verified") to TransferProtocol.names(ack, "failed")
        } finally {
            wants.remove(session); acks.remove(session)
        }
    }

    private fun writeState(dir: File, s: TransferStatus, node: String, verified: List<String>, failed: List<String>) {
        File(dir, "transfer_state.json").writeText(
            JSONObject().put("status", s.name).put("node", node).put("utc_ms", System.currentTimeMillis())
                .put("verified_files", verified.size).put("failed", failed.toString()).toString(2),
        )
    }
}

/** Receives the phone's WANT / ACK replies and its daily summary (declared in the manifest). */
class WatchListenerService : WearableListenerService() {
    /** Must return at once: WANT and ACK of the transfer itself arrive on this same thread. */
    override fun onMessageReceived(ev: MessageEvent) =
        if (ev.path == TransferProtocol.PULL) com.wearlab.watch.daily.DailyEngine.pulled(this, ev.sourceNodeId) else PhoneSync.dispatch(ev)

    override fun onDataChanged(events: DataEventBuffer) {
        for (e in events) if (e.type == DataEvent.TYPE_CHANGED && e.dataItem.uri.path == TransferProtocol.SUMMARY) {
            DailyPrefs.setSummary(this, String(e.dataItem.data ?: continue)); com.wearlab.watch.daily.DailyEngine.replan()
            com.wearlab.watch.daily.TileUpdate.request(this)
        }
    }
}
