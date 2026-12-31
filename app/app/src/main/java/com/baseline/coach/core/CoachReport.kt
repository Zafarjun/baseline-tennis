package com.baseline.coach.core

import kotlin.math.roundToInt

/** One thing to work on, with the moments that show it. [weight] orders the list. */
data class Finding(val title: String, val detail: String, val drill: String, val moments: List<Long>, val weight: Float)
data class Comparison(val label: String, val now: String, val other: String)
class Report(val findings: List<Finding>, val strengths: List<String>, val highlights: List<Clip>, val comparison: List<Comparison>)

/**
 * Turns measured strokes into advice. A pattern is reported only when enough strokes show it, and
 * everything here is visible from one camera: it cannot judge grip, spin or whether a ball landed in.
 */
object Coach {
    const val UPRIGHT = 0.09f      // hips sank less than this share of standing height
    const val NARROW = 0.22f
    private const val MIN = 6

    fun report(s: Session, previous: Session?): Report {
        val all = s.strokes.filter { it.measured }
        val ground = all.filter { it.type == StrokeType.FOREHAND || it.type == StrokeType.BACKHAND }
        val f = ArrayList<Finding>(); val good = ArrayList<String>()

        val cut = share(s.strokes) { !it.measured }
        if (s.strokes.size >= MIN && cut >= .3f) f.add(Finding("Get your feet in the picture", "You were partly out of the picture on ${pc(cut)} of ${s.strokes.size} strokes, usually at the feet, so your legs could not be measured on those.",
            "Use the wide lens, tilt the phone down until there is floor below your baseline, or move it further back.", s.strokes.filter { !it.measured }.take(4).map { it.tMs }, 2f))

        for (t in listOf(StrokeType.BACKHAND, StrokeType.FOREHAND)) {
            val g = ground.filter { it.type == t }; if (g.size < MIN) continue
            val name = t.label.lowercase(); val up = share(g) { it.drop < UPRIGHT }
            if (up >= .4f) f.add(Finding("Bend your knees on the $name", "You stood nearly upright on ${pc(up)} of ${g.size} ${name}s, so your arm did most of the work.",
                "Shadow swing 10 ${name}s, sinking as you turn and pushing up as you swing. Then hit 20 the same way.", g.sortedBy { it.drop }.take(4).map { it.tMs }, up))
            else if (up <= .2f) good.add("You stayed low on ${pc(1 - up)} of your ${name}s.")
        }
        if (ground.size >= MIN) {
            val n = share(ground) { it.stance < NARROW }
            if (n >= .4f) f.add(Finding("Set a wider base", "Your feet were close together before ${pc(n)} of your groundstrokes.",
                "Take one extra small step before each ball, and land with your feet wider than your shoulders.", ground.sortedBy { it.stance }.take(4).map { it.tMs }, n * .9f))
        }
        val serves = s.strokes.filter { it.type == StrokeType.SERVE }
        if (serves.size >= MIN) {
            // A second serve comes soon after the first, from the same side of the court.
            val second = serves.zipWithNext().filter { (a, b) -> b.tMs - a.tMs < 25_000 && kotlin.math.abs(a.x - b.x) < .07f }.map { it.second }
            val first = serves.size - second.size; val missed = second.size.toFloat() / first
            if (s.kind == "Match" && missed >= .4f) f.add(Finding("Get more first serves in", "At least ${second.size} of your $first first serves needed a second.",
                "Serve 20 balls at about three quarters pace, aiming well inside the box. Add pace only when 14 go in.", second.take(4).map { it.tMs }, missed))
            val m = serves.filter { it.measured }; val up = share(m) { it.drop < UPRIGHT }
            if (m.size >= MIN && up >= .5f) f.add(Finding("Use your legs on the serve", "Your knees barely bent on ${pc(up)} of ${m.size} serves.",
                "Bend as the toss goes up, pause for a moment, then drive up to the ball.", m.sortedBy { it.drop }.take(4).map { it.tMs }, up * .8f))
        }
        val seen = ground.filter { it.reset != null }
        if (seen.size >= 10) {
            val r = share(seen) { it.reset == true }
            if (r < .65f) f.add(Finding("Reset after every shot", "You got back to a ready stance after ${pc(r)} of your shots.",
                "Say \"back\" out loud as you finish each swing, and split step as your opponent hits.", seen.filter { it.reset == false }.take(4).map { it.tMs }, 1 - r))
            else if (r >= .8f) good.add("You reset to a ready stance after ${pc(r)} of your shots.")
        }
        if (ground.size >= 24) {
            val k = ground.size / 3; val a = ground.take(k); val b = ground.takeLast(k)
            val legs = median(a) { it.drop } to median(b) { it.drop }; val hand = median(a) { it.speed } to median(b) { it.speed }
            val lost = maxOf(1 - legs.second / legs.first.coerceAtLeast(.05f), 1 - hand.second / hand.first)
            if (lost >= .2f) f.add(Finding("Build your stamina", if (1 - hand.second / hand.first >= .2f) "Your swing was ${pc(1 - hand.second / hand.first)} slower in the last third than in the first." else "You bent your legs less in the last third than in the first.",
                "Twice a week: 10 rounds of 20 seconds of side to side sprints, with 20 seconds of rest.", b.sortedBy { it.drop }.take(4).map { it.tMs }, lost))
            else good.add("Your legs and swing held up to the end.")
        }
        // The longest exchanges, by strokes seen and then by impacts heard. Clips of the phone being moved are not tennis.
        val rally = s.clips.filter { !it.handled }.sortedByDescending { c -> s.strokes.count { it.tMs in c.startMs..c.endMs } * 10_000L + c.hits * 1000L + c.durationMs }
        return Report(f.sortedByDescending { it.weight }.take(4), good.take(3), rally.take(5).sortedBy { it.startMs }, compare(s, previous))
    }

    private fun compare(s: Session, o: Session?): List<Comparison> {
        if (o == null) return emptyList()
        val out = ArrayList<Comparison>()
        for (t in listOf(StrokeType.FOREHAND, StrokeType.BACKHAND)) {
            val a = s.strokes.filter { it.measured && it.type == t }; val b = o.strokes.filter { it.measured && it.type == t }
            if (a.size < MIN || b.size < MIN) continue
            out.add(Comparison("${t.label}s hit upright", pc(share(a) { it.drop < UPRIGHT }), pc(share(b) { it.drop < UPRIGHT })))
            out.add(Comparison("${t.label} hand speed", "%.1f".format(median(a) { it.speed }), "%.1f".format(median(b) { it.speed })))
        }
        fun seen(x: Session) = x.strokes.filter { it.measured && it.reset != null && (it.type == StrokeType.FOREHAND || it.type == StrokeType.BACKHAND) }
        val a = seen(s); val b = seen(o)
        if (a.size >= MIN && b.size >= MIN) out.add(Comparison("Reset after a shot", pc(share(a) { it.reset == true }), pc(share(b) { it.reset == true })))
        return out
    }

    private fun share(l: List<Stroke>, p: (Stroke) -> Boolean) = if (l.isEmpty()) 0f else l.count(p).toFloat() / l.size
    private fun median(l: List<Stroke>, v: (Stroke) -> Float) = StrokeAnalyzer.pct(l.map(v), .5f)
    private fun pc(v: Float) = "${(v * 100).roundToInt()}%"
}
