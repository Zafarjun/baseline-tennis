package com.baseline.coach

import com.baseline.coach.core.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SessionTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun session(): Session {
        val at = java.util.GregorianCalendar(2026, 11, 30, 12, 0).timeInMillis   // midday, so the date is the same in every time zone
        val d = tmp.newFolder(at.toString())
        val s = Session(d, Quality.SAVER, at, "Match", 60_000)
        for (i in 1..3) { File(d, "clip_00$i.mp4").writeText("video"); s.clips.add(Clip("clip_00$i.mp4", i * 10_000L, i * 10_000L + 6000, 5)) }
        s.save(); return s
    }

    @Test fun scoreFollowsThePointsAndCanBeFilledInLater() {
        val s = session(); val (a, b, c) = s.clips
        s.setWinner(a, true); s.setWinner(b, false); s.setWinner(c, true)
        assertEquals("0-0, 0-0", s.scoreBefore(a).toString()); assertEquals("15-15", s.scoreBefore(c).call)
        s.setWinner(b, true); assertEquals("30-0", s.scoreBefore(c).call)
        s.setWinner(b, null); assertNull(s.winner(b))
        val again = Session.load(s.dir)!!; assertEquals(true, again.winner(c)); assertEquals(2, again.results.size)
        // Tapped after the point ended but before the next one: it belongs to the point just played.
        s.results.add(PointResult(28_000, false)); assertEquals(false, s.winner(b))
    }

    @Test fun aDyingPhoneCannotLoseSavedPoints() {
        val s = session(); val f = File(s.dir, Session.FILE); val good = f.readText()
        File(s.dir, "session.tmp").writeText(good); f.delete()                        // died between the two steps of saving
        assertEquals(3, Session.load(s.dir)!!.clips.size)
        File(s.dir, "session.tmp").writeText(good.take(40)); f.writeText("")          // both damaged
        assertEquals(3, Session.load(s.dir)!!.clips.size)
    }

    @Test fun readsSessionsSavedByTheFirstVersion() {
        val s = session()
        File(s.dir, Session.FILE).writeText("""{"quality":"SAVER","createdAt":5,"kind":"Match","totalMs":9,"clips":[{"file":"clip_001.mp4","start":1,"end":2,"bytes":3}],"strokes":[]}""")
        val r = Session.load(s.dir)!!; assertEquals(1, r.clips.size); assertFalse("strokes were never measured, so they must be now", r.analysed)
    }

    @Test fun sessionsCanBeNamedAndFound() {
        val s = session(); assertTrue(s.matches("")); assertTrue(s.matches("match december 2026")); assertFalse(s.matches("june"))
        s.rename("  Club final vs Sam "); val again = Session.load(s.dir)!!
        assertEquals("Club final vs Sam", again.name); assertTrue(again.matches("sam FINAL")); assertTrue("still found by date", again.matches("dec 30, 2026")); assertFalse(again.matches("sam june"))
    }

    @Test fun deletingAPointRemovesItsVideo() { val s = session(); val c = s.clips[1]; s.delete(c); assertFalse(File(s.dir, c.file).exists()); assertEquals(2, Session.load(s.dir)!!.clips.size) }

    @Test fun pointsCutInTwoAreRejoined() {
        val s = session(); s.clips.add(Clip("clip_004.mp4", 36_800, 40_000, 7)); s.clips.add(Clip("clip_005.mp4", 44_000, 48_000, 7)); File(s.dir, "clip_004.mp4").writeText("video"); File(s.dir, "clip_005.mp4").writeText("video")
        val parts = s.splitPoints().single(); assertEquals(listOf(30_000L, 36_800L), parts.map { it.startMs })
        s.merge(parts, File(s.dir, "clip_003_whole.mp4").apply { writeText("both") })
        val c = Session.load(s.dir)!!.clips; assertEquals(4, c.size); assertEquals(30_000L to 40_000L, c[2].startMs to c[2].endMs); assertFalse(File(s.dir, "clip_003.mp4").exists()); assertTrue(s.splitPoints().isEmpty())
    }
}
