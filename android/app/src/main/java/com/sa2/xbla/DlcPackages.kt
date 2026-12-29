package com.sa2.xbla

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Xbox LIVE marketplace packages (DLC) of Sonic Adventure 2. The launcher copies a chosen package into the DLC folder
 * (Sa2Paths.dlcDir); the game installs the packages found there at its next start (android/game/src/sa2_android_dlc.cpp).
 * The header layout is the one that installer reads: the magic, the content type at 0x344, the title ID at 0x360 and the
 * display name (UTF-16, big-endian) at 0x411, all big-endian.
 */
object DlcPackages {
    /** Marketplace content (content type 2): what DLC packages carry. */
    const val CONTENT_TYPE_MARKETPLACE = 2L

    private const val HEADER_BYTES = 0x500
    private const val CONTENT_TYPE_OFFSET = 0x344
    private const val TITLE_ID_OFFSET = 0x360
    private const val DISPLAY_NAME_OFFSET = 0x411
    private const val DISPLAY_NAME_CHARS = 64

    class Header(val titleId: Long, val contentType: Long, val name: String)

    /** The header of an Xbox LIVE, PIRS or CON package. Throws IOException for any other file. */
    fun readHeader(file: File): Header {
        if (file.length() < HEADER_BYTES) throw IOException("No es un paquete Xbox LIVE")
        RandomAccessFile(file, "r").use { f ->
            val head = ByteArray(HEADER_BYTES)
            f.readFully(head)
            val magic = String(head, 0, 4, Charsets.US_ASCII)
            if (magic != "LIVE" && magic != "PIRS" && magic != "CON ") throw IOException("No es un paquete Xbox LIVE")
            return Header(
                titleId = be32(head, TITLE_ID_OFFSET),
                contentType = be32(head, CONTENT_TYPE_OFFSET),
                name = displayName(head),
            )
        }
    }

    /** Refuses a package that is not DLC for Sonic Adventure 2. */
    fun check(header: Header) {
        if (header.titleId != LauncherActivity.SA2_TITLE_ID) {
            throw IOException("Ese paquete no es de Sonic Adventure 2 (título %08X).".format(header.titleId))
        }
        if (header.contentType != CONTENT_TYPE_MARKETPLACE) {
            throw IOException("Ese paquete no es DLC (tipo de contenido %X).".format(header.contentType))
        }
    }

    /**
     * The name of the copy in the DLC folder: the package's own file name, reduced to safe characters. The installer keeps
     * a list file of its own in that folder, so that name is never used.
     */
    fun fileNameFor(displayName: String?): String {
        val base = displayName.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        val safe = base.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim()
        return if (safe.isEmpty() || safe.startsWith(".") || safe == "installed.txt") {
            "dlc-${System.currentTimeMillis()}.pkg"
        } else {
            safe
        }
    }

    private fun be32(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xFF) shl 24) or ((b[off + 1].toLong() and 0xFF) shl 16) or
            ((b[off + 2].toLong() and 0xFF) shl 8) or (b[off + 3].toLong() and 0xFF)

    private fun displayName(head: ByteArray): String {
        val sb = StringBuilder()
        for (i in 0 until DISPLAY_NAME_CHARS) {
            val off = DISPLAY_NAME_OFFSET + 2 * i
            val ch = ((head[off].toInt() and 0xFF) shl 8) or (head[off + 1].toInt() and 0xFF)
            if (ch == 0) break
            sb.append(if (ch < 0x80) ch.toChar() else '?')
        }
        return sb.toString()
    }
}
