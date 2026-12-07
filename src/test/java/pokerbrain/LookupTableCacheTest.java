package pokerbrain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pokerbrain.simulator.LookupTableCache;
import pokerbrain.simulator.LookupTableGenerator;

import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class LookupTableCacheTest {

    @TempDir Path dir;

    @Test
    void roundTripAndCorruptionDetection() throws Exception {
        Path file = dir.resolve("sub/lookup.bin");
        assertNull(LookupTableCache.read(file), "fichier absent");

        int[] generated = LookupTableCache.loadOrGenerate(file);
        assertTrue(Files.isRegularFile(file), "le cache est écrit");
        assertArrayEquals(LookupTableGenerator.generate(), generated);
        assertArrayEquals(generated, LookupTableCache.read(file));

        // Un octet modifié au milieu des données : le CRC doit le refuser
        try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "rw")) {
            raf.seek(raf.length() / 2);
            int b = raf.read();
            raf.seek(raf.length() / 2);
            raf.write(b ^ 0xFF);
        }
        assertNull(LookupTableCache.read(file), "corruption détectée");

        // Fichier tronqué
        Files.write(file, new byte[100]);
        assertNull(LookupTableCache.read(file));
        assertArrayEquals(generated, LookupTableCache.loadOrGenerate(file), "régénéré après corruption");
        assertArrayEquals(generated, LookupTableCache.read(file), "et réécrit");
    }
}
