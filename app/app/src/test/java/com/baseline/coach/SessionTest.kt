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
        assertEquals("0-0, 0-0", s.scoreBefore(a).toString()); assertEquals("15-15", s.scoreBefore(c).call("me", "them"))
        s.setWinner(b, true); assertEquals("30-0", s.scoreBefore(c).call("me", "them"))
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

    private fun seen(c: Clip, near: Double, right: Double) = Seen(c.startMs, c.startMs + 2000, c.startMs + 5000, true, Side.NEAR, right, .02, near)

    @Test fun theAppScoresAndThePlayerOverrules() {
        val s = session(); val (a, b, c) = s.clips; s.seen = listOf(seen(a, .95, .95), seen(b, .95, .05), seen(c, .95, .95)); s.save()
        assertEquals(3 to 0, s.score().points); assertEquals(true, s.winner(b)); assertNull(s.marked(b)); assertEquals(true, s.boardBefore(b).aServes)
        s.setWinner(b, false); assertEquals(2 to 1, s.score().points); assertEquals(false, s.winner(b))
        s.setWinner(b, null, counts = false); assertNull(s.marked(b)); assertEquals(2 to 0, s.score().points)
        s.setWinner(b, null); assertEquals("the app decides again", 3 to 0, s.score().points)
        s.fix(Fix(b.endMs, Score(emptyList(), 4 to 2, 0 to 1))); val again = Session.load(s.dir)!!
        assertEquals(Score(emptyList(), 4 to 2, 1 to 1), again.score()); assertEquals(Score(emptyList(), 4 to 2, 0 to 1), again.scoreBefore(again.clips[2]))
    }

    @Test fun withoutTheAppTheTapsAreTheScore() {
        val s = session(); s.auto = false; s.seen = listOf(seen(s.clips[0], .95, .95)); s.save(); assertTrue(s.score().isStart); assertTrue(s.unsure().isEmpty())
        s.setWinner(s.clips[1], false); assertEquals(0 to 1, s.score().points)
        s.fix(Fix(s.clips[1].endMs, Score(emptyList(), 1 to 0))); s.setWinner(s.clips[2], true); assertEquals(Score(emptyList(), 1 to 0, 1 to 0), Session.load(s.dir)!!.score())
    }

    @Test fun playersCanBeNamed() {
        val s = session(); assertEquals("Player A" to "Player B", s.a to s.b); s.players(" Sam ", ""); val again = Session.load(s.dir)!!
        assertEquals("Sam" to "Player B", again.a to again.b); assertTrue(again.matches("sam")); assertEquals("Advantage Sam", Score(points = 4 to 3).call(again.a, again.b))
    }

    @Test fun aVideoWithTwoPointsIsParted() {
        val s = session(); val c = s.clips[1]; s.seen = listOf(seen(c, .9, .9), Seen(c.startMs, c.startMs + 4500, c.startMs + 5500, true, Side.NEAR, .1, .02, .1))
        val parts = listOf("a" to 0L..2500L, "b" to 4000L..6000L).map { (n, r) -> Clip("clip_002_$n.mp4", c.startMs + r.first, c.startMs + r.last, 4, apart = true).also { File(s.dir, it.file).writeText("part") } }
        s.split(c, parts); val again = Session.load(s.dir)!!; assertEquals(4, again.clips.size); assertFalse(File(s.dir, "clip_002.mp4").exists())
        assertEquals(listOf(parts[0].startMs, parts[1].startMs), again.seen.map { it.clip }); assertTrue("never joined again", again.splitPoints().isEmpty())
    }

    /** Early recordings have late sound. The corrected copies take over together, or not at all. */
    @Test fun lateSoundIsCorrectedOnce() {
        val s = session(); File(s.dir, Session.FILE).writeText(File(s.dir, Session.FILE).readText().replace("\"late\":0,", "").replace(",\"late\":0", "")); val old = Session.load(s.dir)!!; assertEquals(110L, old.late)
        old.retimed(old.clips.associate { c -> c.file to File(s.dir, c.file.replace(".mp4", "_s.mp4")).apply { writeText("moved") } })
        val again = Session.load(s.dir)!!; assertEquals(0L, again.late); assertEquals(3, again.clips.size); assertTrue(again.clips.all { it.file.endsWith("_s.mp4") }); assertFalse(File(s.dir, "clip_001.mp4").exists())
    }
}
