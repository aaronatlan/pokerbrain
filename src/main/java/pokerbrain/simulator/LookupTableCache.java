package pokerbrain.simulator;

import pokerbrain.Log;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.zip.CRC32;

/**
 * Cache de la lookup table : en mémoire (une seule génération par JVM) et sur disque
 * dans ~/.pokerbrain/cache, avec un en-tête (magic, version, taille) et un CRC32.
 * Un fichier absent, tronqué ou corrompu est ignoré : la table est régénérée puis réécrite.
 */
public final class LookupTableCache {

    private static final int MAGIC = 0x504B4C54;   // "PKLT"
    private static final int VERSION = 1;
    private static final int HEADER = 4 * 4 + 8;     // magic, version, taille, réservé, crc

    private static volatile int[] shared;

    private LookupTableCache() {}

    public static Path defaultPath() {
        return Paths.get(System.getProperty("user.home"), ".pokerbrain", "cache", "lookup-v" + VERSION + ".bin");
    }

    /** Table partagée par toute la JVM : lue sur disque si possible, sinon générée puis écrite. */
    public static int[] get() {
        int[] t = shared;
        if (t == null) {
            synchronized (LookupTableCache.class) {
                t = shared;
                if (t == null) {
                    t = loadOrGenerate(defaultPath());
                    shared = t;
                }
            }
        }
        return t;
    }

    public static int[] loadOrGenerate(Path path) {
        int[] t = read(path);
        if (t != null) return t;
        t = LookupTableGenerator.generate();
        try {
            write(t, path);
        } catch (IOException | RuntimeException e) {
            Log.warn("LookupTable", "écriture du cache impossible (" + path + ")", e);
        }
        return t;
    }

    /** Lit la table, ou null si le fichier est absent ou invalide. */
    public static int[] read(Path path) {
        if (!Files.isRegularFile(path)) return null;
        try (FileChannel ch = FileChannel.open(path, StandardOpenOption.READ)) {
            long expected = HEADER + 4L * LookupTableGenerator.TABLE_SIZE;
            if (ch.size() != expected) return null;
            ByteBuffer buf = ByteBuffer.allocate((int) expected).order(ByteOrder.LITTLE_ENDIAN);
            while (buf.hasRemaining() && ch.read(buf) >= 0) { }
            buf.flip();
            if (buf.getInt() != MAGIC || buf.getInt() != VERSION
                    || buf.getInt() != LookupTableGenerator.TABLE_SIZE) return null;
            buf.getInt();
            long crc = buf.getLong();
            CRC32 c = new CRC32();
            c.update(buf.duplicate());
            if (c.getValue() != crc) return null;
            int[] t = new int[LookupTableGenerator.TABLE_SIZE];
            buf.asIntBuffer().get(t);
            return t;
        } catch (IOException e) {
            Log.warn("LookupTable", "lecture du cache impossible", e);
            return null;
        }
    }

    public static void write(int[] table, Path path) throws IOException {
        ByteBuffer body = ByteBuffer.allocate(4 * table.length).order(ByteOrder.LITTLE_ENDIAN);
        body.asIntBuffer().put(table);
        CRC32 c = new CRC32();
        c.update(body.duplicate());
        ByteBuffer head = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN);
        head.putInt(MAGIC).putInt(VERSION).putInt(table.length).putInt(0).putLong(c.getValue()).flip();

        Files.createDirectories(path.getParent());
        Path tmp = Files.createTempFile(path.getParent(), "lookup", ".tmp");
        try (FileChannel ch = FileChannel.open(tmp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            while (head.hasRemaining()) ch.write(head);
            while (body.hasRemaining()) ch.write(body);
        }
        // Écriture atomique : un autre processus ne lit jamais un fichier à moitié écrit
        Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
