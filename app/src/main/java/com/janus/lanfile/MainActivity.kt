package com.janus.lanfile

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.webkit.MimeTypeMap
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var tvIp: TextView
    private lateinit var etPort: EditText
    private lateinit var btnRecv: Button
    private lateinit var tvStatus: TextView
    private lateinit var tvReceived: TextView
    private lateinit var btnCopy: Button
    private lateinit var etHost: EditText
    private lateinit var etSendPort: EditText
    private lateinit var btnPick: Button
    private lateinit var btnMedia: Button
    private lateinit var btnText: Button
    private lateinit var btnClip: Button
    private lateinit var tvFile: TextView
    private lateinit var btnSend: Button
    private lateinit var tvLog: TextView
    private lateinit var pbProgress: ProgressBar
    private lateinit var tvProgress: TextView
    private lateinit var scroll: ScrollView

    private var server: ServerSocket? = null
    private val queue = ArrayList<OutItem>()

    private class OutItem(
        val kind: Int,
        val name: String,
        val size: Long,
        val opener: () -> InputStream?,
        val uri: Uri? = null
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvIp = findViewById(R.id.tvIp)
        etPort = findViewById(R.id.etPort)
        btnRecv = findViewById(R.id.btnRecv)
        tvStatus = findViewById(R.id.tvStatus)
        tvReceived = findViewById(R.id.tvReceived)
        btnCopy = findViewById(R.id.btnCopy)
        etHost = findViewById(R.id.etHost)
        etSendPort = findViewById(R.id.etSendPort)
        btnPick = findViewById(R.id.btnPick)
        btnMedia = findViewById(R.id.btnMedia)
        btnText = findViewById(R.id.btnText)
        btnClip = findViewById(R.id.btnClip)
        tvFile = findViewById(R.id.tvFile)
        btnSend = findViewById(R.id.btnSend)
        tvLog = findViewById(R.id.tvLog)
        pbProgress = findViewById(R.id.pbProgress)
        tvProgress = findViewById(R.id.tvProgress)
        scroll = findViewById(R.id.scroll)

        refreshIp()

        btnRecv.setOnClickListener {
            if (server == null) startServer() else stopServer()
        }
        btnPick.setOnClickListener { pick(REQ_PICK, null) }
        btnMedia.setOnClickListener { chooseMedia() }
        btnText.setOnClickListener { showTextDialog() }
        btnClip.setOnClickListener { addClipboard() }
        btnSend.setOnClickListener { sendAll() }
        btnCopy.setOnClickListener { copyReceived() }
    }

    override fun onResume() {
        super.onResume()
        refreshIp()
        scroll.fullScroll(View.FOCUS_UP)
    }

    override fun onDestroy() {
        super.onDestroy()
        stopServer()
    }

    // ---------- 本机 IP ----------

    private fun refreshIp() {
        tvIp.text = localIp()
    }

    private fun localIp(): String {
        try {
            var best = ""
            var fallback = ""
            val ifs = NetworkInterface.getNetworkInterfaces() ?: return "未连接"
            while (ifs.hasMoreElements()) {
                val ni = ifs.nextElement()
                val up = try {
                    ni.isUp && !ni.isLoopback
                } catch (e: Exception) {
                    false
                }
                if (!up) continue
                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val a = addrs.nextElement()
                    if (a is Inet4Address && !a.isLoopbackAddress) {
                        val ip = a.hostAddress ?: continue
                        if (ip.startsWith("192.168.")) return ip
                        if (best.isEmpty() && (ip.startsWith("10.") || ip.startsWith("172."))) {
                            best = ip
                        }
                        if (fallback.isEmpty()) fallback = ip
                    }
                }
            }
            return when {
                best.isNotEmpty() -> best
                fallback.isNotEmpty() -> fallback
                else -> "未连接"
            }
        } catch (e: Exception) {
            return "未连接"
        }
    }

    // ---------- 收件队列 ----------

    private fun addUri(u: Uri) {
        val name = queryName(u)
        val size = querySize(u)
        queue.add(OutItem(0, name, size, { contentResolver.openInputStream(u) }, u))
        refreshQueue()
    }

    private fun addText(base: String, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val ts = System.currentTimeMillis().toString()
        val name = base + "-" + ts.substring(ts.length - 8) + ".txt"
        queue.add(OutItem(1, name, bytes.size.toLong(), { ByteArrayInputStream(bytes) }))
        refreshQueue()
        toast("已加入 " + name)
    }

    private fun refreshQueue() {
        if (queue.isEmpty()) {
            tvFile.text = "未选择内容"
            return
        }
        var total = 0L
        var unknown = 0
        val sb = StringBuilder()
        for (q in queue) {
            if (q.size >= 0) total += q.size else unknown++
            if (sb.isNotEmpty()) sb.append("、")
            sb.append(q.name)
        }
        val totalText = when {
            total == 0L && unknown > 0 -> "大小未知"
            unknown > 0 -> fmt(total) + "（另有 " + unknown + " 项大小未知）"
            else -> fmt(total)
        }
        tvFile.text = queue.size.toString() + " 项：" + sb + "\n共 " + totalText
    }

    private fun showTextDialog() {
        val et = EditText(this)
        et.hint = "输入要发送的文字"
        et.minLines = 4
        et.gravity = Gravity.TOP
        AlertDialog.Builder(this)
            .setTitle("发送文本")
            .setView(et)
            .setPositiveButton("加入") { _, _ ->
                val t = et.text.toString()
                if (t.isEmpty()) toast("内容是空的") else addText("文字", t)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun addClipboard() {
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
            val clip = cm?.primaryClip
            val t = if (clip != null && clip.itemCount > 0) {
                clip.getItemAt(0).coerceToText(this)?.toString()
            } else null
            if (t.isNullOrEmpty()) toast("剪贴板是空的") else addText("剪贴板", t)
        } catch (e: Exception) {
            toast("读不到剪贴板")
        }
    }

    private fun pick(req: Int, mimes: Array<String>?) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        if (mimes == null) {
            i.type = "*/*"
        } else {
            i.type = "*/*"
            i.putExtra(Intent.EXTRA_MIME_TYPES, mimes)
        }
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        try {
            startActivityForResult(i, req)
        } catch (e: Exception) {
            toast("没有可用的文件选择器")
        }
    }

    private fun chooseMedia() {
        if (Build.VERSION.SDK_INT >= 33) {
            AlertDialog.Builder(this)
                .setTitle("选择媒体")
                .setItems(arrayOf("图片 / 视频", "音频")) { _, which ->
                    if (which == 0) pickImagesAndVideos() else pick(REQ_MEDIA, arrayOf("audio/*"))
                }
                .show()
        } else {
            pick(REQ_MEDIA, arrayOf("image/*", "video/*", "audio/*"))
        }
    }

    private fun pickImagesAndVideos() {
        try {
            val i = Intent(MediaStore.ACTION_PICK_IMAGES)
            i.type = "*/*"
            i.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 100)
            startActivityForResult(i, REQ_IMAGES)
        } catch (e: Exception) {
            log("系统照片选择器不可用：" + e.message)
            pick(REQ_MEDIA, arrayOf("image/*", "video/*"))
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        if (requestCode != REQ_PICK && requestCode != REQ_MEDIA && requestCode != REQ_IMAGES) return
        val uris = ArrayList<Uri>()
        val clip = data?.clipData
        if (clip != null && clip.itemCount > 0) {
            for (i in 0 until clip.itemCount) {
                val u = clip.getItemAt(i).uri
                if (u != null) uris.add(u)
            }
        } else {
            val u = data?.data
            if (u != null) uris.add(u)
        }
        val seen = LinkedHashSet<String>()
        var skipped = 0
        for (u in uris) {
            if (!seen.add(u.toString())) {
                skipped++
                continue
            }
            addUri(u)
        }
        if (skipped > 0) {
            log("跳过 " + skipped + " 个重复选择；多张图片请改用 媒体 → 图片 / 视频")
            toast("选择器重复返回同一项，已跳过")
        }
    }

    private fun copyReceived() {
        val t = tvReceived.text.toString()
        if (t.isEmpty() || t == "暂无") {
            toast("还没有收到文本")
            return
        }
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("文本", t))
            toast("已复制")
        } catch (e: Exception) {
            toast("复制失败")
        }
    }

    // ---------- 接收 ----------

    private fun startServer() {
        val port = etPort.text.toString().trim().toIntOrNull()
        if (port == null || port < 1024 || port > 65535) {
            toast("端口要填 1024-65535")
            return
        }
        try {
            val ss = ServerSocket(port)
            server = ss
            btnRecv.text = "停止接收"
            tvStatus.text = "接收中，端口 $port"
            log("开始监听 $port")
            Thread {
                while (true) {
                    val c = try {
                        ss.accept()
                    } catch (e: Exception) {
                        break
                    }
                    Thread { handleClient(c) }.start()
                }
                ui {
                    tvStatus.text = "已停止"
                    btnRecv.text = "开始接收"
                }
            }.start()
        } catch (e: Exception) {
            toast("端口不可用：" + e.message)
            log("监听失败：" + e.message)
        }
    }

    private fun stopServer() {
        val ss = server ?: return
        server = null
        try {
            ss.close()
        } catch (e: Exception) {
        }
        ui {
            tvStatus.text = "已停止"
            btnRecv.text = "开始接收"
        }
        log("已停止监听")
    }

    private fun handleClient(s: Socket) {
        try {
            s.use { sock ->
                sock.soTimeout = 30000
                val din = DataInputStream(BufferedInputStream(sock.getInputStream(), 65536))
                val magic = din.readInt()
                if (magic != MAGIC) throw Exception("对方版本不匹配")
                val count = din.readInt()
                if (count <= 0 || count > 10000) throw Exception("条目数异常")
                log("收到 " + count + " 项")
                for (i in 0 until count) {
                    val kind = din.readByte().toInt()
                    val nl = din.readInt()
                    if (nl <= 0 || nl > 1024) throw Exception("文件名异常")
                    val nb = ByteArray(nl)
                    din.readFully(nb)
                    val name = String(nb, Charsets.UTF_8)
                        .replace('/', '_')
                        .replace('\\', '_')
                        .ifEmpty { "recv.bin" }
                    val size = din.readLong()
                    if (size < 0) throw Exception("大小异常")
                    if (kind == 1) {
                        if (size > 1048576) throw Exception("文本太大")
                        val tb = ByteArray(size.toInt())
                        din.readFully(tb)
                        val text = String(tb, Charsets.UTF_8)
                        ui {
                            tvReceived.text = text
                            toast("收到文本，点下面可以复制")
                        }
                        log("收到文本 " + size + " 字节：" + name)
                    } else {
                        saveToDownload(din, name, size)
                        ui { toast("已收到 " + name) }
                    }
                }
                log("全部接收完成")
            }
        } catch (e: Exception) {
            log("接收失败：" + e.message)
            toast("接收失败：" + (e.message ?: "未知错误"))
        }
    }

    private fun saveToDownload(input: InputStream, name: String, total: Long) {
        val cv = ContentValues()
        cv.put(MediaStore.Downloads.DISPLAY_NAME, name)
        cv.put(MediaStore.Downloads.MIME_TYPE, guessMime(name))
        cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        cv.put(MediaStore.Downloads.IS_PENDING, 1)
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
            ?: throw Exception("无法在 Download 建文件")
        val t0 = System.currentTimeMillis()
        var written = 0L
        var tick = 0L
        try {
            val os = contentResolver.openOutputStream(uri) ?: throw Exception("无法写入")
            os.use { out ->
                val bos = BufferedOutputStream(out, 65536)
                val buf = ByteArray(65536)
                var left = total
                while (left > 0) {
                    val want = if (left < buf.size) left.toInt() else buf.size
                    val n = input.read(buf, 0, want)
                    if (n < 0) break
                    bos.write(buf, 0, n)
                    left -= n
                    written += n
                    val now = System.currentTimeMillis()
                    if (now - tick > 150) {
                        tick = now
                        showProgress(written, total, t0)
                    }
                }
                if (left != 0L) {
                    throw Exception("接收不完整，还差 " + left + " 字节")
                }
                bos.flush()
            }
            val done = ContentValues()
            done.put(MediaStore.Downloads.IS_PENDING, 0)
            contentResolver.update(uri, done, null, null)
            hideProgress()
            log("已保存 Download/" + name + "  " + fmt(total))
        } catch (e: Exception) {
            try {
                contentResolver.delete(uri, null, null)
            } catch (e2: Exception) {
            }
            throw e
        }
    }

    // ---------- 发送 ----------

    private fun sendAll() {
        if (queue.isEmpty()) {
            toast("先选内容")
            return
        }
        val host = etHost.text.toString().trim()
        if (host.isEmpty()) {
            toast("填对方 IP")
            return
        }
        val port = etSendPort.text.toString().trim().toIntOrNull()
        if (port == null || port < 1 || port > 65535) {
            toast("端口不对")
            return
        }

        btnSend.isEnabled = false
        log("发送 " + queue.size + " 项 → " + host + ":" + port)
        val items = queue.toList()
        Thread {
            var ok = false
            try {
                val sizes = LongArray(items.size)
                var totalBytes = 0L
                for ((index, item) in items.withIndex()) {
                    if (item.kind == 0) showPreparing(index + 1, items.size, item.name)
                    val actual = resolveActualSize(item)
                    sizes[index] = actual
                    totalBytes += actual
                    if (item.size >= 0) {
                        if (item.size != actual) {
                            log("注意 " + item.name + "：系统标 " + fmt(item.size) + "，实际 " + fmt(actual))
                        }
                    } else {
                        log("实际大小 " + item.name + "：" + fmt(actual))
                    }
                }
                Socket().use { sock ->
                    sock.connect(InetSocketAddress(host, port), 6000)
                    sock.soTimeout = 30000
                    val out = DataOutputStream(BufferedOutputStream(sock.getOutputStream(), 65536))
                    out.writeInt(MAGIC)
                    out.writeInt(items.size)
                    val buf = ByteArray(65536)
                    val t0 = System.currentTimeMillis()
                    var sentAll = 0L
                    var tick = 0L
                    for ((index, item) in items.withIndex()) {
                        val actual = sizes[index]
                        out.writeByte(item.kind)
                        val nb = item.name.toByteArray(Charsets.UTF_8)
                        out.writeInt(nb.size)
                        out.write(nb)
                        out.writeLong(actual)
                        val ins = item.opener()
                        if (ins == null) throw Exception("打不开 " + item.name)
                        var sent = 0L
                        ins.use { input ->
                            while (sent < actual) {
                                val want = minOf(buf.size.toLong(), actual - sent).toInt()
                                val n = input.read(buf, 0, want)
                                if (n < 0) throw Exception(item.name + " 读取提前结束，还差 " + fmt(actual - sent))
                                out.write(buf, 0, n)
                                sent += n
                                val now = System.currentTimeMillis()
                                if (now - tick > 150) {
                                    tick = now
                                    showProgress(sentAll + sent, totalBytes, t0)
                                }
                            }
                        }
                        out.flush()
                        sentAll += sent
                        log("已发 " + item.name + "  " + fmt(actual))
                    }
                    out.flush()
                }
                ok = true
                log("全部发送完成")
            } catch (e: Exception) {
                log("发送失败：" + e.message)
            } finally {
                hideProgress()
                ui {
                    btnSend.isEnabled = true
                    if (ok) {
                        toast("发送完成")
                        queue.removeAll(items)
                        refreshQueue()
                    } else {
                        toast("发送失败")
                    }
                }
            }
        }.start()
    }

    private fun resolveActualSize(item: OutItem): Long {
        if (item.kind == 1) return item.size
        val uri = item.uri
        if (uri != null) {
            var stat = -1L
            try {
                contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    stat = pfd.statSize
                }
            } catch (e: Exception) {
                log("读取大小失败 " + item.name + "：" + e.message)
            }
            if (stat > 0) return stat
        }
        val ins = item.opener() ?: throw Exception("打不开 " + item.name)
        ins.use { input ->
            val buf = ByteArray(65536)
            var count = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                count += n
            }
            return count
        }
    }

    // ---------- 工具 ----------

    private fun queryName(u: Uri): String {
        var name = ""
        try {
            contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val s = c.getString(idx)
                            if (!s.isNullOrEmpty()) name = s
                        }
                    }
                }
        } catch (e: Exception) {
        }
        if (name.isEmpty()) name = "file"
        if (!name.contains('.')) {
            val mime = try {
                contentResolver.getType(u)
            } catch (e: Exception) {
                null
            }
            val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
            if (!ext.isNullOrEmpty()) {
                name += "." + ext
            } else if (name == "file") {
                name = "file.bin"
            }
        }
        return name
    }

    private fun querySize(u: Uri): Long {
        try {
            contentResolver.query(u, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.SIZE)
                        if (idx >= 0 && !c.isNull(idx)) return c.getLong(idx)
                    }
                }
        } catch (e: Exception) {
        }
        return -1L
    }

    private fun fmt(n: Long): String {
        if (n < 0) return "大小未知"
        if (n < 1024) return n.toString() + " B"
        if (n < 1048576) return tenth(n, 1024) + " KB"
        if (n < 1073741824) return tenth(n, 1048576) + " MB"
        return tenth(n, 1073741824) + " GB"
    }

    private fun tenth(n: Long, unit: Long): String {
        val v = n * 10 / unit
        return (v / 10).toString() + "." + (v % 10)
    }

    private fun guessMime(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "mp4" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "pdf" -> "application/pdf"
            "txt" -> "text/plain"
            "zip" -> "application/zip"
            "apk" -> "application/vnd.android.package-archive"
            else -> "application/octet-stream"
        }
    }

    private fun showProgress(done: Long, total: Long, started: Long) {
        val dt = (System.currentTimeMillis() - started).coerceAtLeast(1L)
        val speed = done * 1000L / dt
        ui {
            pbProgress.visibility = View.VISIBLE
            pbProgress.isIndeterminate = false
            tvProgress.visibility = View.VISIBLE
            pbProgress.progress = if (total > 0) ((done * 1000L) / total).toInt().coerceIn(0, 1000) else 0
            tvProgress.text = fmt(done) + " / " + fmt(total) + "   " + fmt(speed) + "/s"
        }
    }

    private fun showPreparing(index: Int, count: Int, name: String) {
        ui {
            pbProgress.visibility = View.VISIBLE
            pbProgress.isIndeterminate = true
            tvProgress.visibility = View.VISIBLE
            tvProgress.text = "准备 " + index + "/" + count + "：" + name
        }
    }

    private fun hideProgress() {
        ui {
            pbProgress.visibility = View.GONE
            pbProgress.isIndeterminate = false
            tvProgress.visibility = View.GONE
        }
    }

    private fun log(s: String) {
        ui { tvLog.append(s + "\n") }
    }

    private fun toast(s: String) {
        ui { Toast.makeText(this@MainActivity, s, Toast.LENGTH_SHORT).show() }
    }

    private fun ui(block: () -> Unit) {
        runOnUiThread {
            try {
                block()
            } catch (e: Exception) {
            }
        }
    }

    companion object {
        private const val REQ_PICK = 1001
        private const val REQ_MEDIA = 1002
        private const val REQ_IMAGES = 1003
        private const val MAGIC = 0x4C465433
    }
}
