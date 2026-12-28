package com.sa2.xbla

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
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
 * The files are checked (size and SHA-1 of default.xex, the XEX2 header of Data_DLL.xex) before they replace the
 * installed game. A raw Xbox LIVE (STFS) package is refused: reading STFS is not on Android yet.
 */
class LauncherActivity : ComponentActivity() {

    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var playButton: Button
    private lateinit var zipButton: Button
    private lateinit var folderButton: Button

    private val pickZip = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) installZip(uri)
    }
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) installFolder(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        refresh()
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
            setOnClickListener { startActivity(Intent(this@LauncherActivity, GameActivity::class.java)) }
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

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(pad(24f), pad(24f), pad(24f), pad(24f))
            addView(title)
            addView(status, lp(pad(16f)))
            addView(progress, lp(pad(12f)))
            addView(playButton, lp(pad(12f)))
            addView(zipButton, lp(pad(8f)))
            addView(folderButton, lp(pad(8f)))
        }
    }

    private fun lp(top: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = top; gravity = Gravity.CENTER_HORIZONTAL }

    private fun refresh() {
        val installed = GameImporter.isInstalled(Sa2Paths.gameDir(this))
        playButton.isEnabled = installed
        status.text = if (installed)
            "Juego instalado. Elige otro paquete para reemplazarlo."
        else
            "Elige el paquete del juego: un ZIP o una carpeta con los archivos extraídos."
    }

    private fun setBusy(busy: Boolean, message: String) {
        status.text = message
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        progress.progress = 0
        zipButton.isEnabled = !busy
        folderButton.isEnabled = !busy
        playButton.isEnabled = !busy && GameImporter.isInstalled(Sa2Paths.gameDir(this))
    }

    private fun fail(message: String) {
        setBusy(false, message)
    }

    private fun installZip(uri: Uri) {
        if (isRawStfs(uri)) {
            fail("Ese archivo es un paquete STFS de Xbox LIVE. Su lector no está en Android todavía: " +
                    "extrae los archivos con el script de PC y elige el ZIP o la carpeta resultante.")
            return
        }
        val size = sizeOf(uri)
        setBusy(true, "Instalando desde el ZIP…")
        Thread {
            val gameDir = Sa2Paths.gameDir(this)
            try {
                val staging = GameImporter.newStaging(gameDir)
                contentResolver.openInputStream(uri)?.use { input ->
                    GameImporter.extractZip(input, size, staging) { raw, total, _ ->
                        if (total > 0) runOnUiThread { progress.progress = (raw * 1000 / total).toInt() }
                    }
                } ?: throw IOException("No se pudo abrir el ZIP")
                GameImporter.commit(staging, gameDir)
                runOnUiThread { done() }
            } catch (e: Exception) {
                runOnUiThread { fail(e.message ?: "No se pudo instalar el juego") }
            }
        }.start()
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
        status.text = "Juego instalado. Pulsa Jugar."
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
