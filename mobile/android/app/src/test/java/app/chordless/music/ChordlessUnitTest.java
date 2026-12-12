package app.chordless.music;

import static org.junit.Assert.assertEquals;

import app.chordless.music.data.LyricsRepo;
import app.chordless.music.ui.ComponentsKt;
import org.junit.Test;

/** Local unit tests for pure helpers (run on the host, no device needed). */
public class ChordlessUnitTest {

    @Test
    public void fmtDur_formatsMinutesAndHours() {
        assertEquals("0:00", ComponentsKt.fmtDur(0));
        assertEquals("3:31", ComponentsKt.fmtDur(211));
        assertEquals("1:05:03", ComponentsKt.fmtDur(3903));
    }

    @Test
    public void fmtMs_formatsMilliseconds() {
        assertEquals("0:05", ComponentsKt.fmtMs(5000));
        assertEquals("12:34", ComponentsKt.fmtMs(754_000));
    }

    @Test
    public void parseLrc_readsTimestamps() {
        String lrc = "[00:01.00] first line\n[01:02.50] second line\nno timestamp";
        java.util.List<kotlin.Pair<Long, String>> lines = LyricsRepo.INSTANCE.parseLrc(lrc);
        assertEquals(2, lines.size());
        assertEquals(1000L, (long) lines.get(0).getFirst());
        assertEquals("first line", lines.get(0).getSecond());
        assertEquals(62500L, (long) lines.get(1).getFirst());
    }
}
