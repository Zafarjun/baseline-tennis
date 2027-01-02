package com.baseline.coach.core

import kotlin.math.roundToInt

/** One thing to work on, with the moments that show it. [weight] orders the list, most useful first. */
data class Finding(val title: String, val detail: String, val drill: String, val moments: List<Long>, val weight: Float)
data class Comparison(val label: String, val now: String, val other: String)
class Report(val findings: List<Finding>, val strengths: List<String>, val highlights: List<Clip>, val comparison: List<Comparison>)

/**
 * Turns measured strokes and ball flights into advice a player can use in the next match. A pattern is reported only when enough
 * shots show it, and [Finding.weight] is how often it happens times how much fixing it is worth: the body behind the ball comes first.
 */
object Coach {
    const val UPRIGHT = 0.09f      // hips sank less than this share of standing height
    const val NARROW = 0.22f
    const val BACKING = -0.15f     // metres towards the net during the swing
    const val STEPPING = 0.10f
    const val SHORT = -0.05f       // the hand never came this close to shoulder height after contact, in body lengths
    const val STIFF = 18f          // degrees the shoulders turned back towards the net
    private const val MIN = 6

    fun report(s: Session, previous: Session?): Report {
        val strokes = ShotLog.strokes(s)
        val all = strokes.filter { it.measured }; val ground = all.filter { it.type.ground }
        val f = ArrayList<Finding>(); val good = ArrayList<String>()
        // Clear patterns come first. Smaller ones only fill the list up to three, so there is always something to work on.
        val minor = ArrayList<Finding>()
        fun tip(clear: Boolean, x: Finding) { if (clear) f.add(x) else minor.add(x) }
        fun worst(l: List<Stroke>, v: (Stroke) -> Float) = l.sortedBy(v).take(4).map { it.tMs }

        // Moving into the ball, or away from it.
        val moved = ground.filter { !it.ahead.isNaN() }
        if (moved.size >= MIN) { val b = share(moved) { it.ahead < BACKING }; val on = share(moved) { it.ahead > STEPPING }
            if (b >= .1f || on <= .55f) tip(b >= .2f || on <= .45f, Finding("Move forward into the ball", (if (b >= .1f) "You were going backwards on ${pc(b)} of your groundstrokes and stepped in on ${pc(on)}." else "You stepped in on ${pc(on)} of your groundstrokes.") + " Stepping in puts your weight behind the shot and takes time away from your opponent.",
                "Start a step behind where you think you need to be, then walk through the ball. Hit 20 in a row that finish with you closer to the net.", worst(moved) { it.ahead }, maxOf(b * 2, 1 - on)))
            else if (on >= .6f) good.add("You stepped into the ball on ${pc(on)} of your groundstrokes.") }

        // A full swing ends high, over the shoulder.
        val swung = ground.filter { !it.finish.isNaN() }
        if (swung.size >= MIN) { val c = share(swung) { it.finish < SHORT }
            if (c >= .2f) { val side = listOf(StrokeType.FOREHAND, StrokeType.BACKHAND).map { t -> t to swung.filter { it.type == t } }.filter { it.second.size >= 4 }.maxByOrNull { x -> share(x.second) { it.finish < SHORT } }
                val on = side?.takeIf { x -> share(x.second) { it.finish < SHORT } > c + .1f }?.first?.label?.lowercase()
                tip(c >= .35f, Finding("Take a full swing" + (on?.let { " on the $it" } ?: ""), "Your hand stopped below the shoulder on ${pc(c)} of your groundstrokes. A swing that stops early loses pace and sends the ball anywhere.",
                    "Let the racket finish over your other shoulder and hold it there for a second. Do 10 without a ball, then 20 with one.", worst(swung.filter { on == null || it.type == side.first }) { it.finish }, c * 1.2f)) }
            else if (c <= .15f) good.add("You finished your swing on ${pc(1 - c)} of your groundstrokes.") }

        // Legs first, then the body turns with them.
        if (ground.size >= MIN) { val up = share(ground) { it.drop < UPRIGHT }
            val side = listOf(StrokeType.BACKHAND, StrokeType.FOREHAND).map { t -> t to ground.filter { it.type == t } }.filter { it.second.size >= MIN }.maxByOrNull { x -> share(x.second) { it.drop < UPRIGHT } }
            val on = side?.takeIf { x -> share(x.second) { it.drop < UPRIGHT }.let { it > up + .1f || it >= .4f && up < .4f } }?.first?.label?.lowercase(); val g = if (on == null) ground else side.second; val u = share(g) { it.drop < UPRIGHT }
            if (u >= .25f) tip(u >= .4f, Finding("Bend your knees more" + (on?.let { " on the $it" } ?: ""), "You stood nearly upright on ${pc(u)} of your ${on?.let { it + "s" } ?: "groundstrokes"}. Bent knees let you push up and turn your whole body into the shot, so your arm does less of the work.",
                "Sink as you turn sideways, then drive up and forward as you swing. Sit on an imaginary chair before every ball in the warm-up.", worst(g) { it.drop }, u * 1.3f))
            else if (up <= .2f) good.add("You stayed low on ${pc(1 - up)} of your groundstrokes.")
            val turning = ground.filter { !it.unwind.isNaN() }; val st = share(turning) { it.unwind < STIFF }
            if (turning.size >= MIN && st >= .25f) tip(st >= .4f, Finding("Turn your body through the shot", "Your shoulders stayed almost still on ${pc(st)} of your groundstrokes, so the arm swung alone.",
                "Show your back shoulder to the net before the bounce, and finish with your chest facing it.", worst(turning) { it.unwind }, st * 1.1f))
            val n = share(ground) { it.stance < NARROW }
            if (n >= .25f) tip(n >= .4f, Finding("Set a wider base", "Your feet were close together before ${pc(n)} of your groundstrokes, which makes it hard to balance and push.",
                "Take one extra small step before each ball, and land with your feet wider than your shoulders.", worst(ground) { it.stance }, n * .8f))
        }
        val deep = ground.filter { !it.courtY.isNaN() }
        if (deep.size >= 10) { val far = share(deep) { it.courtY < -2.2f }
            if (far >= .3f) tip(far >= .5f, Finding("Stand closer to the baseline", "You hit ${pc(far)} of your groundstrokes from more than two metres behind the baseline, which gives your opponent time.",
                "Recover to one step behind the baseline after every shot, and take short balls inside the court.", worst(deep) { it.courtY }, far * .8f)) }

        // What the ball did.
        val shots = ShotLog.of(s); val rally = shots.filter { it.type != StrokeType.SERVE && it.ball?.landed == true }; val called = rally.filter { it.good != null }
        if (called.size >= 10) { val out = called.filter { it.good == false }
            val net = out.filter { it.ball!!.y < Court.NET + .3 }; val long = out.filter { it.ball!!.y > Court.LENGTH }; val wide = out - net.toSet() - long.toSet()
            fun part(l: List<Hitting>) = l.size.toFloat() / called.size
            if (net.size >= 2 && part(net) >= .06f) tip(net.size >= 3 && part(net) >= .12f, Finding("Aim higher over the net", "${net.size} of your ${called.size} rally shots that could be judged went into the net.",
                "Aim a racket length above the tape. From the baseline a higher ball also lands deeper.", net.take(4).map { it.tMs }, part(net) * 3.2f))
            if (long.size >= 2 && part(long) >= .06f) tip(long.size >= 3 && part(long) >= .12f, Finding("Bring the ball down with topspin", "${long.size} of your ${called.size} rally shots that could be judged went long.",
                "Start the racket below the ball and brush up. Aim for the space a step inside the baseline, not the line.", long.take(4).map { it.tMs }, part(long) * 3.2f))
            if (wide.size >= 2 && part(wide) >= .06f) tip(wide.size >= 3 && part(wide) >= .12f, Finding("Leave yourself a safety margin", "${wide.size} of your ${called.size} rally shots that could be judged went wide.",
                "Aim a full step inside the sideline, and hit across the court unless you are well inside it.", wide.take(4).map { it.tMs }, part(wide) * 3f)) }
        val inside = rally.filter { it.good != false && it.type.ground }
        if (inside.size >= 10) { val short = inside.filter { it.ball!!.y < Court.LENGTH - Court.SERVICE }; val p = short.size.toFloat() / inside.size
            if (p >= .35f) tip(p >= .5f, Finding("Hit deeper", "${pc(p)} of your groundstrokes landed short, inside the service line, where your opponent can step in and attack.",
                "Put a towel two steps inside the far baseline and aim for it. Height over the net gives depth, not more force.", short.take(4).map { it.tMs }, p * .9f))
            else if (p <= .25f) good.add("${pc(1 - p)} of your groundstrokes landed beyond the service line.") }

        val serves = strokes.filter { it.type == StrokeType.SERVE }; val served = shots.filter { it.type == StrokeType.SERVE && it.good != null }
        if (served.size >= 8) { val first = served.filterIndexed { i, x -> i == 0 || x.tMs - served[i - 1].tMs > 25_000 || served[i - 1].good == true }; val miss = first.filter { it.good == false }; val m = miss.size.toFloat() / first.size
            if (s.match && first.size >= 6 && m >= .3f) tip(m >= .45f, Finding("Get more first serves in", "${miss.size} of the ${first.size} first serves that could be judged missed the box.",
                "Serve 20 balls at about three quarters pace, aiming well inside the box. Add pace only when 14 go in.", miss.take(4).map { it.tMs }, m)) }
        else if (serves.size >= MIN && s.match) {
            // Without the ball: a second serve comes soon after the first, from the same side of the court.
            val second = serves.zipWithNext().filter { (a, b) -> b.tMs - a.tMs < 25_000 && kotlin.math.abs(a.x - b.x) < .07f }.map { it.second }
            val first = serves.size - second.size; val missed = second.size.toFloat() / first
            if (missed >= .4f) f.add(Finding("Get more first serves in", "At least ${second.size} of your $first first serves needed a second.",
                "Serve 20 balls at about three quarters pace, aiming well inside the box. Add pace only when 14 go in.", second.take(4).map { it.tMs }, missed))
        }
        val m = serves.filter { it.measured }; val straight = share(m) { it.drop < UPRIGHT }
        if (m.size >= MIN && straight >= .3f) tip(straight >= .5f, Finding("Use your legs on the serve", "Your knees barely bent on ${pc(straight)} of ${m.size} serves, so the power came from your arm.",
            "Bend as the toss goes up, pause for a moment, then drive up to the ball.", worst(m) { it.drop }, straight * .9f))

        val seen = ground.filter { it.reset != null }
        if (seen.size >= 10) {
            val r = share(seen) { it.reset == true }
            if (r < .75f) tip(r < .65f, Finding("Get ready again after every shot", "You were back in a ready stance after ${pc(r)} of your shots.",
                "Say \"back\" out loud as you finish each swing, and make a small hop as your opponent hits.", seen.filter { it.reset == false }.take(4).map { it.tMs }, 1 - r))
            else if (r >= .8f) good.add("You were ready again after ${pc(r)} of your shots.")
        }
        if (ground.size >= 24) {
            val k = ground.size / 3; val a = ground.take(k); val b = ground.takeLast(k)
            val legs = median(a) { it.drop } to median(b) { it.drop }; val hand = median(a) { it.speed } to median(b) { it.speed }
            val lost = maxOf(1 - legs.second / legs.first.coerceAtLeast(.05f), 1 - hand.second / hand.first)
            if (lost >= .2f) f.add(Finding("Build your stamina", if (1 - hand.second / hand.first >= .2f) "Your swing was ${pc(1 - hand.second / hand.first)} slower in the last third than in the first." else "You bent your legs less in the last third than in the first.",
                "Twice a week: 10 rounds of 20 seconds of side to side sprints, with 20 seconds of rest.", worst(b) { it.drop }, lost))
            else good.add("Your legs and swing held up to the end.")
        }
        // The longest exchanges, by strokes seen and then by impacts heard. Clips of the phone being moved are not tennis.
        val best = s.clips.filter { !it.handled }.sortedByDescending { c -> maxOf(s.strokes.count { it.tMs in c.startMs..c.endMs } * 2, s.balls.count { it.tMs in c.startMs..c.endMs }) * 10_000L + c.hits * 1000L + c.durationMs }
        return Report(f.sortedByDescending { it.weight } + minor.sortedByDescending { it.weight }.take(maxOf(0, 3 - f.size)), good.take(4), best.take(5).sortedBy { it.startMs }, compare(s, previous))
    }

    private fun compare(s: Session, o: Session?): List<Comparison> {
        if (o == null) return emptyList()
        val out = ArrayList<Comparison>(); val mine = ShotLog.strokes(s); val then = same(s, o)
        for (t in listOf(StrokeType.FOREHAND, StrokeType.BACKHAND)) {
            val a = mine.filter { it.measured && it.type == t }; val b = then.filter { it.measured && it.type == t }
            if (a.size < MIN || b.size < MIN) continue
            out.add(Comparison("${t.label}s hit upright", pc(share(a) { it.drop < UPRIGHT }), pc(share(b) { it.drop < UPRIGHT })))
            out.add(Comparison("${t.label} hand speed, body lengths a second", "%.1f".format(median(a) { it.speed }), "%.1f".format(median(b) { it.speed })))
        }
        fun seen(l: List<Stroke>) = l.filter { it.measured && it.reset != null && it.type.ground }
        val a = seen(mine); val b = seen(then)
        if (a.size >= MIN && b.size >= MIN) out.add(Comparison("Reset after a shot", pc(share(a) { it.reset == true }), pc(share(b) { it.reset == true })))
        return out
    }

    /** The strokes in [o] of the person [s] is about. In doubles others play at the near end too, so without knowing who is who there is nothing to compare. */
    private fun same(s: Session, o: Session): List<Stroke> {
        if (s.doubles && s.me == null) return emptyList()
        if (!o.doubles || o.me != null) return ShotLog.strokes(o)
        val me = s.me ?: return emptyList(); val people = People.of(o.strokes)
        return People.nearest(people.map { it.look }, me)?.let { people[it].strokes } ?: emptyList()
    }

    private fun share(l: List<Stroke>, p: (Stroke) -> Boolean) = if (l.isEmpty()) 0f else l.count(p).toFloat() / l.size
    private fun median(l: List<Stroke>, v: (Stroke) -> Float) = StrokeAnalyzer.pct(l.map(v), .5f)
    private fun pc(v: Float) = "${(v * 100).roundToInt()}%"
}
