package com.sa2.xbla

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException

/**
 * Installs the game from the user's own copy and starts it. Two ways in, both through the system file picker:
 *   - a ZIP with the package's files extracted (default.xex, gd/DLL/xbox 360/Data_DLL.xex, ...)
 *   - a folder with the same files
 *   - the Xbox LIVE package itself (a file with no extension, magic "LIVE")
 * A raw Xbox LIVE (STFS) package is also accepted: the SDK's own reader extracts it (native code). The files are
 * checked (size and SHA-1 of default.xex, the XEX2 header of Data_DLL.xex) before they replace the installed game.
 *
 * DLC packages are imported the same way (DlcPackages) into the DLC folder; the game installs them at its next start.
 * Jugar prepares the shaders first when they are not prepared yet, then starts the game.
 */
class LauncherActivity : ComponentActivity() {
    companion object {
        /** Sonic Adventure 2 (XBLA) title ID, the one in the STFS header and in codegen/renut_config.toml. */
        const val SA2_TITLE_ID = 0x58411202L
    }

    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var playButton: Button
    private lateinit var zipButton: Button
    private lateinit var folderButton: Button
    private lateinit var prepareButton: Button
    private lateinit var dlcButton: Button
    private lateinit var sessionText: TextView

    // Jugar was pressed before the shaders were prepared: the game starts when the preparation has finished.
    private var pendingPlay = false

    // The game's preparation run: the game returns RESULT_OK when it has written its end mark.
    private val prepareLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        onPrepareResult()
    }

    private val pickZip = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) installFile(uri)
    }
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) installFolder(uri)
    }
    private val pickDlc = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) installDlc(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        refresh()
    }

    // Coming back from the game: the activity resumes without being created again, so the session summary (written
    // by GameActivity when it stops) is read here.
    override fun onResume() {
        super.onResume()
        if (::sessionText.isInitialized) refresh()
    }

    private fun buildUi(): View {
        val dp = resources.displayMetrics.density
        fun pad(v: Float) = (v * dp).toInt()

        val title = TextView(this).apply {
            text = "Sonic Adventure 2"
            setTextColor(Color.WHITE)
            textSize = 26f
            gravity = Gravity.CENTER
        }
        status = TextView(this).apply {
            setTextColor(Color.LTGRAY)
            textSize = 15f
            gravity = Gravity.CENTER
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            visibility = View.GONE
            max = 1000
        }
        playButton = Button(this).apply {
            text = "Jugar"
            setOnClickListener { onPlay() }
        }
        zipButton = Button(this).apply {
            text = "Elegir ZIP del paquete extraído"
            isAllCaps = false
            setOnClickListener { pickZip.launch(arrayOf("*/*")) }
        }
        folderButton = Button(this).apply {
            text = "Elegir carpeta extraída"
            isAllCaps = false
            setOnClickListener { pickFolder.launch(null) }
        }

        prepareButton = Button(this).apply {
            text = "Preparar shaders"
            isAllCaps = false
            setOnClickListener { startPrepare() }
        }
        dlcButton = Button(this).apply {
            text = "Importar paquete de DLC"
            isAllCaps = false
            setOnClickListener { pickDlc.launch(arrayOf("*/*")) }
        }

        sessionText = TextView(this).apply {
            setTextColor(Color.LTGRAY)
            textSize = 14f
            gravity = Gravity.CENTER
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(pad(24f), pad(24f), pad(24f), pad(24f))
            addView(title)
            addView(status, lp(pad(16f)))
            addView(progress, lp(pad(12f)))
            addView(playButton, lp(pad(12f)))
            addView(zipButton, lp(pad(8f)))
            addView(folderButton, lp(pad(8f)))
            addView(prepareButton, lp(pad(8f)))
            addView(dlcButton, lp(pad(8f)))
            addView(section("Ajustes"), lp(pad(28f)))
            addView(checkBox("Sincronizar con la pantalla (vsync). Se aplica al reiniciar el juego", AppSettings.vsync(this@LauncherActivity)) {
                AppSettings.setVsync(this@LauncherActivity, it)
            }, lp(pad(8f)))
            addView(checkBox("Mostrar contador de fps en el juego", AppSettings.showFps(this@LauncherActivity)) {
                AppSettings.setShowFps(this@LauncherActivity, it)
            }, lp(pad(8f)))
            addView(checkBox("Vibración del teléfono", AppSettings.vibration(this@LauncherActivity)) {
                AppSettings.setVibration(this@LauncherActivity, it)
            }, lp(pad(8f)))
            addView(checkBox("Ocultar los controles táctiles al usar un mando", AppSettings.hideTouchWithGamepad(this@LauncherActivity)) {
                AppSettings.setHideTouchWithGamepad(this@LauncherActivity, it)
            }, lp(pad(8f)))
            addView(section("Rendimiento"), lp(pad(28f)))
            addView(checkBox("Presentar en hilo propio. Se aplica al reiniciar el juego", AppSettings.presentOwnThread(this@LauncherActivity)) {
                AppSettings.setPresentOwnThread(this@LauncherActivity, it)
            })
            addView(checkBox("Render dinámico de Vulkan. Se aplica al reiniciar el juego", AppSettings.dynamicRendering(this@LauncherActivity)) {
                AppSettings.setDynamicRendering(this@LauncherActivity, it)
            })
            addView(checkBox("Tolerar texturas vacías (prueba). Se aplica al reiniciar el juego", AppSettings.allowInvalidFetch(this@LauncherActivity)) {
                AppSettings.setAllowInvalidFetch(this@LauncherActivity, it)
            })
            addView(checkBox("Estado dinámico extendido (cull y front face). Se aplica al reiniciar el juego", AppSettings.extendedDynamicState(this@LauncherActivity)) {
                AppSettings.setExtendedDynamicState(this@LauncherActivity, it)
            })
            addView(checkBox("Consultas de oclusión (prueba en Mali: desactivar). Se aplica al reiniciar el juego", AppSettings.occlusionQueries(this@LauncherActivity)) {
                AppSettings.setOcclusionQueries(this@LauncherActivity, it)
            })
            addView(sessionText, lp(pad(8f)))
        }
        // The whole launcher scrolls: the settings are below the install and play buttons, and on a short screen the
        // column is taller than the window. fillViewport keeps it centred when it fits.
        return ScrollView(this).apply {
            isFillViewport = true
            addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun section(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 20f
        gravity = Gravity.CENTER
    }

    private fun checkBox(label: String, checked: Boolean, onChange: (Boolean) -> Unit) = CheckBox(this).apply {
        text = label
        setTextColor(Color.WHITE)
        isChecked = checked
        setOnCheckedChangeListener { _, on -> onChange(on) }
    }

    private fun lp(top: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = top; gravity = Gravity.CENTER_HORIZONTAL }

    private fun refresh() {
        sessionText.text = AppSettings.lastSession(this)?.let {
            String.format(java.util.Locale.US,
                "Última sesión: %.1f fps de media, el peor medio segundo %.1f fps (%d frames).",
                it.avgFps, it.worstFps, it.frames)
        } ?: "Todavía no hay sesiones medidas. Juega y vuelve aquí para ver los fps."
        val installed = GameImporter.isInstalled(Sa2Paths.gameDir(this))
        val prepared = installed && Sa2Prepare.isPrepared(this)
        playButton.isEnabled = installed
        prepareButton.isEnabled = installed && !prepared
        dlcButton.isEnabled = installed
        status.text = when {
            !installed -> "Elige el paquete del juego: un ZIP o una carpeta con los archivos extraídos."
            !prepared -> "Juego instalado. Al pulsar Jugar se preparan los shaders en este teléfono (una sola vez)."
            else -> "Listo para jugar. Elige otro paquete para reemplazar el juego."
        }
    }

    /** Jugar: the shaders are prepared first when they are not yet, then the game starts as usual. */
    private fun onPlay() {
        if (!GameImporter.isInstalled(Sa2Paths.gameDir(this))) return
        if (Sa2Prepare.isPrepared(this)) {
            startGame()
        } else {
            pendingPlay = true
            startPrepare()
        }
    }

    private fun startGame() {
        startActivity(Intent(this, GameActivity::class.java))
    }

    /** Runs the game once with the route that makes the shaders (Sa2Prepare). Play stays off until it is done. */
    private fun startPrepare() {
        if (!GameImporter.isInstalled(Sa2Paths.gameDir(this))) return
        playButton.isEnabled = false
        prepareButton.isEnabled = false
        status.text = "Preparando shaders en el teléfono. Déjala abierta hasta que termine (varios minutos)."
        val intent = Intent(this, GameActivity::class.java).putExtra(GameActivity.EXTRA_PREPARE, true)
        prepareLauncher.launch(intent)
    }

    private fun onPrepareResult() {
        val play = pendingPlay
        pendingPlay = false
        if (Sa2Prepare.finishedOk(this)) {
            Sa2Prepare.markPrepared(this)
            refresh()
            if (play) {
                startGame()
            } else {
                status.text = "Shaders preparados. Pulsa Jugar."
            }
        } else {
            refresh()
            status.text = "La preparación no terminó. Pulsa Jugar para volver a intentarlo."
        }
    }

    private fun setBusy(busy: Boolean, message: String) {
        status.text = message
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        progress.progress = 0
        zipButton.isEnabled = !busy
        folderButton.isEnabled = !busy
        dlcButton.isEnabled = !busy && GameImporter.isInstalled(Sa2Paths.gameDir(this))
        playButton.isEnabled = !busy && GameImporter.isInstalled(Sa2Paths.gameDir(this))
    }

    private fun fail(message: String) {
        setBusy(false, message)
    }

    /** Picks a ZIP, or a raw STFS package (Xbox LIVE), by the file's first bytes. */
    private fun installFile(uri: Uri) {
        if (isRawStfs(uri)) installStfs(uri) else installZip(uri)
    }

    private fun installZip(uri: Uri) {
        val size = sizeOf(uri)
        setBusy(true, "Instalando desde el ZIP…")
        Thread {
            val gameDir = Sa2Paths.gameDir(this)
            var staging: File? = null
            try {
                val dir = GameImporter.newStaging(gameDir)
                staging = dir
                contentResolver.openInputStream(uri)?.use { input ->
                    GameImporter.extractZip(input, size, dir) { raw, total, _ ->
                        if (total > 0) runOnUiThread { progress.progress = (raw * 1000 / total).toInt() }
                    }
                } ?: throw IOException("No se pudo abrir el ZIP")
                GameImporter.commit(dir, gameDir)
                runOnUiThread { done() }
            } catch (e: Exception) {
                staging?.let { GameImporter.deleteRecursively(it) }
                runOnUiThread { fail(e.message ?: "No se pudo instalar el juego") }
            }
        }.start()
    }

    /**
     * A raw Xbox LIVE package: copied to the cache folder (the SDK reads files, not content:// URIs), checked for the
     * title ID of Sonic Adventure 2, then extracted with the SDK's STFS reader into the staging folder.
     */
    private fun installStfs(uri: Uri) {
        val size = sizeOf(uri)
        setBusy(true, "Copiando el paquete STFS…")
        Thread {
            val gameDir = Sa2Paths.gameDir(this)
            val pkg = File(cacheDir, "sa2-package.live")
            var staging: File? = null
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    pkg.outputStream().use { out -> copyWithProgress(input, out, size) }
                } ?: throw IOException("No se pudo abrir el paquete")

                val titleId = readTitleId(pkg)
                if (titleId != SA2_TITLE_ID) {
                    throw IOException("Ese paquete no es Sonic Adventure 2 (título %08X).".format(titleId))
                }
                runOnUiThread { progress.visibility = View.GONE; status.text = "Extrayendo el paquete…" }
                val dir = GameImporter.newStaging(gameDir)
                staging = dir
                val error = NativeBridge.extractStfs(pkg, dir)
                if (error.isNotEmpty()) throw IOException(error)
                GameImporter.commit(dir, gameDir)
                runOnUiThread { done() }
            } catch (e: Exception) {
                staging?.let { GameImporter.deleteRecursively(it) }
                runOnUiThread { fail(e.message ?: "No se pudo instalar el juego") }
            } finally {
                pkg.delete()
            }
        }.start()
    }

    /**
     * A DLC package: copied to the cache folder, checked (Xbox LIVE header, Sonic Adventure 2's title, marketplace content),
     * then copied into the DLC folder. The game installs it at its next start.
     */
    private fun installDlc(uri: Uri) {
        val size = sizeOf(uri)
        val name = displayNameOf(uri)
        setBusy(true, "Copiando el DLC…")
        Thread {
            val tmp = File(cacheDir, "dlc-import.pkg")
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    tmp.outputStream().use { out -> copyWithProgress(input, out, size) }
                } ?: throw IOException("No se pudo abrir el paquete de DLC")
                val header = DlcPackages.readHeader(tmp)
                DlcPackages.check(header)
                val dir = Sa2Paths.dlcDir(this).apply { mkdirs() }
                val target = File(dir, DlcPackages.fileNameFor(name))
                tmp.copyTo(target, overwrite = true)
                runOnUiThread {
                    setBusy(false, "DLC \"${header.name.ifEmpty { target.name }}\" importado. Se instala al iniciar el juego.")
                }
            } catch (e: Exception) {
                runOnUiThread { fail(e.message ?: "No se pudo importar el DLC") }
            } finally {
                tmp.delete()
            }
        }.start()
    }

    private fun displayNameOf(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && !c.isNull(i)) return c.getString(i)
            }
        }
        return null
    }

    private fun copyWithProgress(input: java.io.InputStream, out: java.io.OutputStream, total: Long) {
        val buf = ByteArray(1 shl 16)
        var done = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            done += n
            if (total > 0) runOnUiThread { progress.progress = (done * 1000 / total).toInt() }
        }
    }

    /** Title ID from an STFS header: big-endian at 0x360 (the same offset ContentManager and the port's extractor use). */
    private fun readTitleId(pkg: File): Long {
        java.io.RandomAccessFile(pkg, "r").use { f ->
            val head = ByteArray(0x364)
            f.readFully(head)
            val magic = String(head, 0, 4, Charsets.US_ASCII)
            if (magic != "LIVE" && magic != "PIRS" && magic != "CON ") throw IOException("No es un paquete STFS")
            return ((head[0x360].toLong() and 0xFF) shl 24) or ((head[0x361].toLong() and 0xFF) shl 16) or
                ((head[0x362].toLong() and 0xFF) shl 8) or (head[0x363].toLong() and 0xFF)
        }
    }

    private fun installFolder(treeUri: Uri) {
        val source = DocumentFile.fromTreeUri(this, treeUri)
        if (source == null || !source.isDirectory) {
            fail("No se pudo leer la carpeta elegida")
            return
        }
        setBusy(true, "Copiando la carpeta…")
        Thread {
            val gameDir = Sa2Paths.gameDir(this)
            try {
                val staging = GameImporter.newStaging(gameDir)
                copyTree(source, staging)
                GameImporter.commit(staging, gameDir)
                runOnUiThread { done() }
            } catch (e: Exception) {
                runOnUiThread { fail(e.message ?: "No se pudo instalar el juego") }
            }
        }.start()
    }

    private fun done() {
        progress.visibility = View.GONE
        zipButton.isEnabled = true
        folderButton.isEnabled = true
        refresh()
        // A new install invalidates the preparation (the marker is the installed file's timestamp): prepare it now.
        if (!Sa2Prepare.isPrepared(this)) startPrepare()
    }

    /** Copies a SAF folder into [dst]. Mac metadata (__MACOSX, ._ files) is skipped. */
    private fun copyTree(src: DocumentFile, dst: File) {
        dst.mkdirs()
        for (child in src.listFiles()) {
            val name = child.name ?: continue
            if (name == "__MACOSX" || name.startsWith("._")) continue
            val out = File(dst, name)
            when {
                child.isDirectory -> copyTree(child, out)
                child.isFile -> contentResolver.openInputStream(child.uri)?.use { input ->
                    out.outputStream().use { input.copyTo(it) }
                }
            }
        }
    }

    private fun sizeOf(uri: Uri): Long {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.SIZE)
                if (i >= 0 && !c.isNull(i)) return c.getLong(i)
            }
        }
        return -1L
    }

    /** True when the file starts with the STFS magic ("LIVE" or "PIRS"), not with the ZIP magic ("PK"). */
    private fun isRawStfs(uri: Uri): Boolean {
        val head = ByteArray(4)
        val n = contentResolver.openInputStream(uri)?.use { it.read(head) } ?: return false
        if (n < 4) return false
        val magic = String(head, Charsets.US_ASCII)
        return magic == "LIVE" || magic == "PIRS"
    }
}
