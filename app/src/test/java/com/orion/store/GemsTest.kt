package com.orion.store

import com.orion.store.data.*
import com.orion.store.data.Gems.DAY_MS
import org.junit.Assert.*
import org.junit.Test

/** Weekly Gem picker and the Ghost Trial timeline (pure logic, no Android). */
class GemsTest {
    private val desc = "A thoughtfully built open source app that does one thing well and respects privacy."
    private fun app(id: String, cat: String = "Music", stars: Int? = 10, date: String? = null, pkg: String? = "org.$id",
                    platform: String = Platform.ANDROID, shots: Int = 3, repo: String? = "x/$id") =
        AppItem(id = id, name = id, description = desc, icon = "https://i/$id.png", githubRepo = repo, packageName = pkg, category = cat,
            platform = platform, screenshots = List(shots) { "s$it" }, stars = stars,
            availableVersions = date?.let { listOf(VersionOption(date = it)) } ?: emptyList())
    private val byCat: (AppItem, String) -> Boolean = { a, g -> a.category.equals(g, true) }
    private val now = Gems.epochDay("2026-12-01")!! * DAY_MS + 3_600_000

    @Test fun datesRoundTrip() {
        assertEquals("1970-01-01", Gems.isoDate(0)); assertEquals("1969-12-31", Gems.isoDate(-1)); assertEquals("2025-12-01", Gems.isoDate(20423))
        for (d in listOf(-800L, 0L, 59L, 60L, 11016L, 20423L, 21000L, 40000L)) assertEquals(d, Gems.epochDay(Gems.isoDate(d)))
        assertEquals(Gems.epochDay("2024-03-01")!! - 1, Gems.epochDay("2024-02-29")); assertNull(Gems.epochDay("nope"))
        assertEquals(30L, Gems.daysBetween("2025-11-01", 20423)); assertEquals(0L, Gems.daysBetween("2030-01-01", 20423))
    }

    @Test fun weeksStartOnMonday() {
        val mon = Gems.epochDay("2026-11-30")!! * DAY_MS; val sunEnd = Gems.epochDay("2026-12-07")!! * DAY_MS - 1
        assertEquals(Gems.week(mon), Gems.week(sunEnd)); assertEquals(Gems.week(mon) + 1, Gems.week(sunEnd + 1))
        assertEquals(sunEnd + 1, Gems.nextWeekAt(mon + 5 * 3_600_000))
    }

    @Test fun countdownLabels() {
        assertEquals("6d 4h", Gems.leftLabel(6 * DAY_MS + 4 * 3_600_000 + 5)); assertEquals("14h 22m", Gems.leftLabel(14 * 3_600_000L + 22 * 60_000))
        assertEquals("1m", Gems.leftLabel(30_000)); assertEquals("0m", Gems.leftLabel(-5))
    }

    @Test fun candidatesSkipWhatCantBeAGem() {
        val apps = listOf(
            app("a1"), app("a2", stars = 30, date = "2026-11-20"), app("pc", platform = Platform.PC), app("nopkg", pkg = null),
            app("norepo", repo = null), app("fossil", date = "2023-01-01"), app("other", cat = "Games"), app("installed"),
            app("seen"), app("shortdesc").copy(description = "tiny"), app("noicon").copy(icon = ""),
        )
        val ids = Gems.candidates(apps, listOf("Music"), setOf("seen"), setOf("ORG.INSTALLED"), byCat, now / DAY_MS).map { it.id }.toSet()
        assertEquals(setOf("a1", "a2"), ids)
        assertTrue(Gems.candidates(apps, emptyList(), emptySet(), emptySet(), byCat, now / DAY_MS).isEmpty())
        assertEquals(1, Gems.candidates(listOf(app("direct", repo = null).copy(downloadUrl = "https://x/a.apk")), listOf("Music"), emptySet(), emptySet(), byCat, now / DAY_MS).size)
    }

    @Test fun popularAppsAreNeverGems() {
        val pool = (1..20).map { app("m$it", stars = it * 100) }
        val picks = (0 until 300).mapNotNull { w -> Gems.pick(pool, listOf("Music"), emptySet(), emptySet(), byCat, now + w * 7 * DAY_MS, 42)?.id }
        assertTrue(picks.none { it in setOf("m17", "m18", "m19", "m20") })
        assertTrue("variety across weeks", picks.toSet().size >= 4)
    }

    @Test fun pickIsStableAllWeekAndSkipsChangeIt() {
        val pool = (1..20).map { app("m$it", stars = it * 100) }
        val p = Gems.pick(pool, listOf("Music"), emptySet(), emptySet(), byCat, now, 7)
        assertEquals(p, Gems.pick(pool, listOf("Music"), emptySet(), emptySet(), byCat, now + 2 * DAY_MS, 7))
        assertTrue((0..5).map { Gems.pick(pool, listOf("Music"), emptySet(), emptySet(), byCat, now, 7, it) }.toSet().size > 1)
        assertNull(Gems.pick(pool, listOf("Games"), emptySet(), emptySet(), byCat, now, 7))
        assertEquals("solo", Gems.pick(listOf(app("solo", stars = null)), listOf("Music"), emptySet(), emptySet(), byCat, now, 1)?.id)
    }

    @Test fun freshAppsScoreHigher() {
        val today = now / DAY_MS
        assertTrue(Gems.score(app("fresh", date = "2026-11-25"), 0.0, today) > Gems.score(app("old", date = "2025-09-01"), 0.0, today))
    }

    @Test fun ghostTimeline() {
        val t0 = GhostTrial("a1", "A1", "org.a1", requestedAt = now)
        assertEquals(Gems.Step.WAITING, Gems.step(t0, false, now + DAY_MS))
        assertEquals(Gems.Step.FORGET, Gems.step(t0, false, now + 4 * DAY_MS))
        assertEquals(t0, Gems.activate(t0, false, now))
        val t1 = Gems.activate(t0, true, now + 3_600_000)
        assertEquals(now + 3_600_000 + 7 * DAY_MS, t1.endsAt); assertEquals(t1, Gems.activate(t1, true, now + 9 * DAY_MS))
        assertEquals(Gems.Step.RUNNING, Gems.step(t1, true, now + 2 * DAY_MS))
        assertEquals(Gems.Step.REMIND, Gems.step(t1, true, t1.endsAt!! - 3_600_000))
        assertEquals(Gems.Step.RUNNING, Gems.step(t1.copy(reminded = true), true, t1.endsAt!! - 3_600_000))
        assertEquals(Gems.Step.ENDED, Gems.step(t1, true, t1.endsAt!!))
        assertEquals(Gems.Step.GONE, Gems.step(t1, false, now + DAY_MS))
        assertEquals(1f, Gems.progressLeft(t1, t1.startedAt!!)); assertEquals(0f, Gems.progressLeft(t1, t1.endsAt!! + 5))
        assertFalse(Gems.shouldNudge(t1.copy(nudgedAt = now), now + DAY_MS - 1)); assertTrue(Gems.shouldNudge(t1.copy(nudgedAt = now), now + DAY_MS))
    }
}
