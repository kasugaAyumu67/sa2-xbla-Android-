package com.sa2.xbla;

import java.io.*;
import java.nio.file.*;
import java.util.zip.*;

public class ImporterCheck {
    static void zip(File out, String[][] entries) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out))) {
            for (String[] e : entries) {
                z.putNextEntry(new ZipEntry(e[0]));
                z.write(e[1].getBytes("US-ASCII"));
                z.closeEntry();
            }
        }
    }
    static void expectFail(String label, String want, Runnable r) {
        try { r.run(); System.out.println("FAIL " + label + ": no error"); }
        catch (Throwable t) {
            String msg = String.valueOf(t.getMessage());
            System.out.println((msg.contains(want) ? "PASS " : "FAIL ") + label + ": " + msg);
        }
    }
    public static void main(String[] a) throws Exception {
        Path base = Files.createTempDirectory("sa2imp");
        File gameDir = base.resolve("game").toFile();

        // 1) zip with a wrong default.xex (size) and a valid DLL header: must be refused by size
        File z1 = base.resolve("bad_size.zip").toFile();
        zip(z1, new String[][]{{"default.xex", "xx"}, {"gd/DLL/xbox 360/Data_DLL.xex", "XEX2data"}});
        expectFail("bad size", "bytes", () -> {
            try {
                File st = GameImporter.newStaging(gameDir);
                GameImporter.extractZip(new FileInputStream(z1), z1.length(), st, null);
                GameImporter.commit(st, gameDir);
            } catch (IOException e) { throw new RuntimeException(e.getMessage()); }
        });

        // 2) zip-slip: an entry that leaves the staging folder must be refused during extraction
        File z2 = base.resolve("slip.zip").toFile();
        zip(z2, new String[][]{{"../../escape.txt", "x"}});
        expectFail("zip slip", "Ruta no permitida", () -> {
            try {
                File st = GameImporter.newStaging(gameDir);
                GameImporter.extractZip(new FileInputStream(z2), z2.length(), st, null);
            } catch (IOException e) { throw new RuntimeException(e.getMessage()); }
        });

        // 3) no default.xex at all
        File z3 = base.resolve("none.zip").toFile();
        zip(z3, new String[][]{{"readme.txt", "hola"}});
        expectFail("missing default.xex", "No se encuentra default.xex", () -> {
            try {
                File st = GameImporter.newStaging(gameDir);
                GameImporter.extractZip(new FileInputStream(z3), z3.length(), st, null);
                GameImporter.commit(st, gameDir);
            } catch (IOException e) { throw new RuntimeException(e.getMessage()); }
        });

        // 4) correct default.xex size is impossible to fake (SHA-1 differs): the SHA message must appear
        File st4 = GameImporter.newStaging(gameDir);
        byte[] big = new byte[(int) GameImporter.XEX_SIZE];
        try (OutputStream o = new FileOutputStream(new File(st4, "default.xex"))) { o.write(big); }
        new File(st4, "gd/DLL/xbox 360").mkdirs();
        try (OutputStream o = new FileOutputStream(new File(st4, "gd/DLL/xbox 360/Data_DLL.xex"))) { o.write("XEX2".getBytes()); }
        expectFail("wrong sha1", "SHA-1", () -> {
            try { GameImporter.commit(st4, gameDir); } catch (IOException e) { throw new RuntimeException(e.getMessage()); }
        });

        System.out.println("gameDir installed? " + GameImporter.isInstalled(gameDir) + " (must be false)");
        System.out.println("escape.txt leaked outside staging? " + new File(base.toFile().getParentFile(), "escape.txt").exists() + " (must be false)");
    }
}
