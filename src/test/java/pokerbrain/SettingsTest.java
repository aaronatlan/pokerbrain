package pokerbrain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

public class SettingsTest {

    @Test
    void savesAndReloadsWithBounds(@TempDir Path dir) throws Exception {
        Path f = dir.resolve("sub/settings.properties");
        Settings s = Settings.load(f);
        assertEquals(Settings.Language.FR, s.language());
        assertEquals(100, s.cashStackBB());
        s.setCashStackBB(10_000);        // borné
        s.setTournamentStackBB(30);
        s.setHandsPerLevel(7);
        s.setShowEquity(false);
        s.setBotSpeed(2);
        s.save();
        Settings back = Settings.load(f);
        assertEquals(Settings.CASH_STACK_MAX, back.cashStackBB());
        assertEquals(30, back.tournamentStackBB());
        assertEquals(7, back.handsPerLevel());
        assertFalse(back.showEquity());
        assertEquals(2.0, back.botSpeed());
    }

    @Test
    void invalidValuesFallBackToDefaults(@TempDir Path dir) throws Exception {
        Path f = dir.resolve("settings.properties");
        Files.writeString(f, "language=klingon\ncash.stackBB=abc\ntournament.handsPerLevel=-4\ngame.botSpeed=fast\n");
        Settings s = Settings.load(f);
        assertEquals(Settings.Language.FR, s.language());
        assertEquals(100, s.cashStackBB());
        assertEquals(Settings.LEVEL_MIN, s.handsPerLevel());
        assertEquals(1.0, s.botSpeed());
    }
}
