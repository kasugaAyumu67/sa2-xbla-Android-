package com.sa2.xbla;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

/**
 * Installs Sonic Adventure 2 (XBLA, title 58411202, default.xex 0.0.0.3) from your own copy of the game.
 *
 * Two sources reach the same place: a ZIP with the extracted package, or a folder with it (the launcher copies a
 * picked SAF folder into the staging folder). Both go through the same steps: extract into `<game>.import`, find the
 * folder that holds default.xex, check the two files the game needs, then swap the folder in. If anything fails the
 * previous installation stays. No Android dependencies, so the logic can be tested on the host.
 *
 * The files the game needs (see android/README.md):
 *   default.xex                         10166272 bytes, SHA-1 8591ADA2D5A07BA4DD2301925E874921E2DAB80E
 *   gd/DLL/xbox 360/Data_DLL.xex        the stage module; an XEX2 file (its size is not fixed)
 *
 * A raw STFS package (the file Xbox LIVE stores, magic "LIVE" or "PIRS") is refused by the launcher before this
 * class sees it: reading STFS is not on Android yet.
 */
public final class GameImporter {

    public static final String XEX_SHA1 = "8591ADA2D5A07BA4DD2301925E874921E2DAB80E";
    public static final long XEX_SIZE = 10166272L;
    public static final String DLL_PATH = "gd/DLL/xbox 360/Data_DLL.xex";

    public interface Progress {
        /** rawBytes: bytes read from the ZIP so far. totalBytes: ZIP size, or -1 if unknown. */
        void onProgress(long rawBytes, long totalBytes, String entryName);
    }

    public static final class ImportException extends IOException {
        public ImportException(String message) {
            super(message);
        }
    }

    private GameImporter() {}

    /** True when the game folder holds files of the right size. The full SHA-1 is checked at install time only. */
    public static boolean isInstalled(File gameDir) {
        File xex = new File(gameDir, "default.xex");
        File dll = new File(gameDir, DLL_PATH);
        return xex.isFile() && xex.length() == XEX_SIZE && dll.isFile();
    }

    /** The staging folder for an install: <game>.import, empty. */
    public static File newStaging(File gameDir) throws IOException {
        File staging = stagingOf(gameDir);
        deleteRecursively(staging);
        mkdirs(staging);
        return staging;
    }

    /** Extracts a ZIP into [dest] (a staging folder). Entries that leave the folder are refused. */
    public static void extractZip(InputStream zip, long zipSize, File dest, Progress progress) throws IOException {
        CountingInputStream counter = new CountingInputStream(zip);
        byte[] buf = new byte[1 << 16];
        boolean any = false;
        try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(counter))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                any = true;
                String name = e.getName();
                if (isJunk(name)) continue;  // macOS metadata: __MACOSX/ and ._ files
                File out = resolve(dest, name);
                if (e.isDirectory()) {
                    mkdirs(out);
                    continue;
                }
                mkdirs(out.getParentFile());
                try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) {
                    int n;
                    while ((n = zin.read(buf)) != -1) {
                        os.write(buf, 0, n);
                        if (progress != null) progress.onProgress(counter.count, zipSize, name);
                    }
                }
            }
        } catch (ZipException e) {
            throw new ImportException("El archivo no es un ZIP válido");
        }
        if (!any) throw new ImportException("El ZIP está vacío");
    }

    /**
     * Checks the staging folder, then makes it the game folder. The staging folder is always removed.
     * Call after the files are in [staging] (extracted from a ZIP, or copied from a folder).
     */
    public static void commit(File staging, File gameDir) throws IOException {
        File parent = gameDir.getAbsoluteFile().getParentFile();
        File old = new File(parent, gameDir.getName() + ".old");
        try {
            File root = findRoot(staging);
            validate(root);

            deleteRecursively(old);
            boolean hadOld = gameDir.exists();
            if (hadOld && !gameDir.renameTo(old)) {
                throw new ImportException("No se pudo apartar la instalación anterior");
            }
            if (!root.renameTo(gameDir)) {
                if (hadOld) old.renameTo(gameDir);  // put the previous install back
                throw new ImportException("No se pudo instalar el juego");
            }
        } finally {
            deleteRecursively(staging);
        }
        deleteRecursively(old);
    }

    private static File stagingOf(File gameDir) {
        File parent = gameDir.getAbsoluteFile().getParentFile();
        return new File(parent, gameDir.getName() + ".import");
    }

    private static boolean isJunk(String name) {
        String n = name.replace('\\', '/');
        if (n.startsWith("__MACOSX/")) return true;
        String last = n.substring(n.lastIndexOf('/') + 1);
        return last.startsWith("._");
    }

    /** Resolves an entry name inside [base] and refuses paths that leave it ("zip slip"). */
    static File resolve(File base, String entryName) throws IOException {
        String n = entryName.replace('\\', '/');
        if (n.startsWith("/") || n.matches("^[A-Za-z]:.*")) {
            throw new ImportException("Ruta no permitida en el ZIP: " + entryName);
        }
        File f = new File(base, n);
        String canonicalBase = base.getCanonicalPath();
        String canonical = f.getCanonicalPath();
        if (!canonical.equals(canonicalBase) && !canonical.startsWith(canonicalBase + File.separator)) {
            throw new ImportException("Ruta no permitida en el ZIP: " + entryName);
        }
        return f;
    }

    /** The folder that holds default.xex: the staging folder, or its single subfolder (a ZIP with one top folder). */
    private static File findRoot(File staging) throws ImportException {
        if (new File(staging, "default.xex").isFile()) return staging;
        File[] kids = staging.listFiles();
        if (kids != null) {
            for (File kid : kids) {
                if (kid.isDirectory() && new File(kid, "default.xex").isFile()) return kid;
            }
        }
        throw new ImportException("No se encuentra default.xex. Elige la carpeta o el ZIP con los archivos del juego extraídos.");
    }

    private static void validate(File root) throws IOException {
        File xex = new File(root, "default.xex");
        if (xex.length() != XEX_SIZE) {
            throw new ImportException("default.xex tiene " + xex.length() + " bytes; se esperaban " + XEX_SIZE
                    + ". Solo se admite Sonic Adventure 2 (XBLA) versión 0.0.0.3.");
        }
        String sha = sha1(xex);
        if (!XEX_SHA1.equalsIgnoreCase(sha)) {
            throw new ImportException("default.xex no coincide con Sonic Adventure 2 (XBLA) 0.0.0.3 (SHA-1 " + sha + ").");
        }
        File dll = new File(root, DLL_PATH);
        if (!dll.isFile()) {
            throw new ImportException("Falta " + DLL_PATH + ". Va en el mismo paquete que default.xex.");
        }
        byte[] magic = new byte[4];
        try (InputStream in = new FileInputStream(dll)) {
            if (in.read(magic) != 4 || !"XEX2".equals(new String(magic, "US-ASCII"))) {
                throw new ImportException("Data_DLL.xex no es un archivo XEX2.");
            }
        }
    }

    static String sha1(File f) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02X", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static void mkdirs(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new ImportException("No se pudo crear la carpeta " + dir.getName());
        }
    }

    public static void deleteRecursively(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File kid : kids) deleteRecursively(kid);
        }
        f.delete();
    }

    /** Counts the raw bytes read from the ZIP, for the progress bar. */
    private static final class CountingInputStream extends FilterInputStream {
        long count;

        CountingInputStream(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b != -1) count++;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) count += n;
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long s = super.skip(n);
            if (s > 0) count += s;
            return s;
        }
    }
}
