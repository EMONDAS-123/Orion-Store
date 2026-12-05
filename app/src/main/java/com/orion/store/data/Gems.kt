package com.orion.store.data

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Weekly Gem + Ghost Trial.
 *
 * Once a week Orion picks one under-the-radar app from the genres the pilot chose: alive, polished, not installed, never offered
 * before, and outside the most popular part of the catalog. The pilot can try it as a Ghost: it installs like any app, a countdown
 * starts when Android reports it installed, and when the week is up it is removed unless the pilot tapped Keep.
 *
 * Everything here is pure (no Android, no clock reads) so the picker and the ghost timeline are unit tested.
 */
object Gems {
    const val DAY_MS = 86_400_000L
    const val TRIAL_DAYS = 7
    /** A trial that never got installed is forgotten after this long. */
    const val PENDING_TTL_MS = 3 * DAY_MS
    /** "1 day left" reminder window before a ghost ends. */
    const val REMIND_MS = DAY_MS
    /** An ended ghost that needs the pilot (no silent uninstall) is re-asked at most this often. */
    const val NUDGE_EVERY_MS = DAY_MS
    /** Skips per week: "Not for me" picks another gem, twice at most, so the weekly pick stays special. */
    const val SKIPS_PER_WEEK = 2
    /** Apps updated longer ago than this are not gems, they are fossils. */
    const val STALE_DAYS = 540
    /** Only the quieter part of a genre counts as hidden: the most popular 20% is left out. */
    const val POPULAR_CUT = 0.8
    /** The final pick is drawn from this many best-scored candidates, so two pilots with the same genres still see different gems. */
    const val SHORTLIST = 8

    /** Genre chips shown in the picker; labels match catalog categories and the storefront's category presets. */
    val GENRES = listOf(
        "Media", "Music", "Productivity", "Customization", "Privacy", "Social", "Development",
        "Reading", "Games", "Anime", "Health", "Education", "Browsers", "Utility",
    )

    // region time

    /** Monday-based week number since the epoch (1970-01-01 was a Thursday, so shift by 3 days). */
    fun week(now: Long): Long = Math.floorDiv(Math.floorDiv(now, DAY_MS) + 3, 7L)

    /** Epoch millis (UTC) when the week after [now] begins: when the next gem arrives. */
    fun nextWeekAt(now: Long): Long = ((week(now) + 1) * 7 - 3) * DAY_MS

    /** yyyy-MM-dd for an epoch day, without java.time (minSdk 24). Howard Hinnant's civil_from_days. */
    fun isoDate(epochDay: Long): String {
        val z = epochDay + 719468
        val era = Math.floorDiv(z, 146097L)
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        val y = yoe + era * 400 + if (m <= 2) 1 else 0
        return "%04d-%02d-%02d".format(y, m, d)
    }

    /** "6d 4h", "14h 22m", "9m", or "0m" once it is over. */
    fun leftLabel(ms: Long): String {
        if (ms <= 0) return "0m"
        val mins = ms / 60_000; val h = mins / 60; val d = h / 24
        return when {
            d >= 1 -> "${d}d ${h % 24}h"
            h >= 1 -> "${h}h ${mins % 60}m"
            else -> "${max(1, mins)}m"
        }
    }

    // endregion

    // region picking

    /** Can Orion fetch something for it? Catalog apps often resolve their download on demand from the repo, so a repo counts. */
    fun downloadable(a: AppItem) = a.downloadUrl.startsWith("http") || a.variants.isNotEmpty() || a.availableVersions.isNotEmpty() ||
        listOf(a.githubRepo, a.gitlabRepo, a.codebergRepo, a.repoUrl).any { !it.isNullOrBlank() }

    /** Newest known release date (yyyy-MM-dd), or null before the release tier was fetched. */
    fun lastRelease(a: AppItem): String? = a.availableVersions.mapNotNull { it.date.take(10).takeIf { d -> d.length == 10 } }.maxOrNull()

    /** Popularity as one number: stars when known, else downloads scaled down to a star-like range. Null = unknown. */
    fun popularity(a: AppItem): Double? = a.stars?.toDouble() ?: a.downloadCount?.let { it / 50.0 }

    /**
     * Apps that may become this week's gem, before scoring.
     * [exclude]: ids already offered, being tried, or installed. [installedPkgs]: package names present on the phone.
     */
    fun candidates(
        apps: List<AppItem>, genres: Collection<String>, exclude: Set<String>, installedPkgs: Set<String>,
        matches: (AppItem, String) -> Boolean, today: Long,
    ): List<AppItem> {
        if (genres.isEmpty()) return emptyList()
        val staleBefore = isoDate(today - STALE_DAYS)
        val pkgs = installedPkgs.map { it.lowercase() }.toSet()
        return apps.filter { a ->
            a.platform == Platform.ANDROID && a.id !in exclude && !a.packageName.isNullOrBlank() && a.packageName.lowercase() !in pkgs &&
                a.icon.isNotBlank() && a.description.length >= 40 && downloadable(a) &&
                (lastRelease(a)?.let { it >= staleBefore } ?: true) && genres.any { g -> matches(a, g) }
        }
    }

    /**
     * 0..1, higher is a better gem. Hidden-ness weighs most; then how recently it shipped, how polished its page is,
     * and a small bonus for "loved but quiet" (a real star count that is still modest).
     * [popRank]: 0 for the least popular candidate up to 1 for the most popular; null when popularity is unknown.
     */
    fun score(a: AppItem, popRank: Double?, today: Long): Double {
        val hidden = 1.0 - (popRank ?: 0.5)
        val fresh = lastRelease(a)?.let { d ->
            val age = daysBetween(d, today)
            when { age <= 30 -> 1.0; age <= 120 -> 0.75; age <= 365 -> 0.45; else -> 0.2 }
        } ?: 0.5
        val polish = min(1.0, a.screenshots.size / 3.0) * 0.6 + min(1.0, a.description.length / 160.0) * 0.4
        val loved = if ((a.stars ?: 0) in 50..5000) 1.0 else 0.0
        return hidden * 0.45 + fresh * 0.25 + polish * 0.2 + loved * 0.1
    }

    /** Days from an ISO date to [today] (epoch day); dates in the future count as today. */
    fun daysBetween(iso: String, today: Long): Long = epochDay(iso)?.let { max(0L, today - it) } ?: 0L

    /** Epoch day for yyyy-MM-dd (inverse of [isoDate], Hinnant's days_from_civil), null when it isn't a date. */
    fun epochDay(iso: String): Long? {
        val p = iso.take(10).split('-'); if (p.size != 3) return null
        val y0 = p[0].toLongOrNull() ?: return null; val m = p[1].toLongOrNull() ?: return null; val d = p[2].toLongOrNull() ?: return null
        if (m !in 1..12 || d !in 1..31) return null
        val y = if (m <= 2) y0 - 1 else y0
        val era = Math.floorDiv(y, 400L)
        val yoe = y - era * 400
        val doy = (153 * (if (m > 2) m - 3 else m + 9) + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097 + doe - 719468
    }

    /**
     * This week's gem, or null when nothing in the chosen genres qualifies.
     * Deterministic for a given (week, salt, skips): reopening Orion shows the same gem all week.
     */
    fun pick(
        apps: List<AppItem>, genres: Collection<String>, exclude: Set<String>, installedPkgs: Set<String>,
        matches: (AppItem, String) -> Boolean, now: Long, salt: Long, skips: Int = 0,
    ): AppItem? {
        val today = Math.floorDiv(now, DAY_MS)
        val pool = candidates(apps, genres, exclude, installedPkgs, matches, today)
        if (pool.isEmpty()) return null
        // Rank popularity inside the pool, so "hidden" is relative to what the pilot could be offered
        val known = pool.mapNotNull { a -> popularity(a)?.let { a.id to it } }.sortedBy { it.second }
        val rank = known.mapIndexed { i, (id, _) -> id to if (known.size == 1) 0.5 else i.toDouble() / (known.size - 1) }.toMap()
        val quiet = pool.filter { (rank[it.id] ?: 0.0) <= POPULAR_CUT }.ifEmpty { pool }
        val short = quiet.sortedWith(compareByDescending<AppItem> { score(it, rank[it.id], today) }.thenBy { it.id }).take(SHORTLIST)
        val seed = mix(week(now) * 1_000_003L + salt * 31 + skips)
        return short[(abs(seed) % short.size).toInt()]
    }

    /** SplitMix64 finalizer: spreads nearby seeds (consecutive weeks) across the shortlist. */
    fun mix(x: Long): Long {
        var z = x + -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    /** Stable per-pilot salt: the profile's creation time when there is one, mixed with the genre choice. */
    fun salt(createdAt: Long, genres: Collection<String>): Long = createdAt xor genres.sorted().joinToString(",").hashCode().toLong()

    // endregion

    // region ghost timeline

    /** A trial starts counting when Android reports the app installed, not when the download was asked for. */
    fun activate(t: GhostTrial, installed: Boolean, now: Long): GhostTrial =
        if (t.startedAt == null && installed) t.copy(startedAt = now, endsAt = now + TRIAL_DAYS * DAY_MS) else t

    enum class Step { WAITING, FORGET, RUNNING, REMIND, ENDED, GONE }

    /**
     * What the background sweep should do with one trial right now.
     * WAITING: not installed yet. FORGET: never got installed, drop it. RUNNING: nothing to do. REMIND: send the one-day warning.
     * ENDED: the week is up, remove it (or ask). GONE: the pilot already uninstalled it, drop it quietly.
     */
    fun step(t: GhostTrial, installed: Boolean, now: Long): Step {
        val ends = t.endsAt
        return when {
            ends == null -> if (installed) Step.RUNNING else if (now - t.requestedAt > PENDING_TTL_MS) Step.FORGET else Step.WAITING
            !installed -> Step.GONE
            now >= ends -> Step.ENDED
            !t.reminded && ends - now <= REMIND_MS -> Step.REMIND
            else -> Step.RUNNING
        }
    }

    /** An ended trial that needs the pilot is nudged again only once a day. */
    fun shouldNudge(t: GhostTrial, now: Long) = now - t.nudgedAt >= NUDGE_EVERY_MS

    /** Fraction of the trial left, 1 at the start down to 0, for the countdown ring. Pending trials read full. */
    fun progressLeft(t: GhostTrial, now: Long): Float {
        val s = t.startedAt ?: return 1f; val e = t.endsAt ?: return 1f
        if (e <= s) return 0f
        return ((e - now).toDouble() / (e - s)).coerceIn(0.0, 1.0).toFloat()
    }

    // endregion
}
