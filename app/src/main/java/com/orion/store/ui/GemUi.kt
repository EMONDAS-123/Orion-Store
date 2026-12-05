package com.orion.store.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.orion.store.R
import com.orion.store.data.*
import kotlinx.coroutines.delay

/** Wall clock that ticks every [periodMs], for countdowns. */
@Composable
private fun rememberNow(periodMs: Long = 30_000): Long {
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(periodMs); value = System.currentTimeMillis() } }
    return now
}

/** Opens the installed app itself. */
private fun launch(ctx: android.content.Context, pkg: String) = runCatching {
    ctx.packageManager.getLaunchIntentForPackage(pkg)?.let { ctx.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** The storefront slot: the intro until genres are picked, then this week's gem, or a note when the genres ran dry. */
@Composable
fun GemSection(vm: MainViewModel, modifier: Modifier = Modifier) {
    val s = LocalS.current
    if (!s.gemEnabled) return
    Box(modifier.padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 4.dp)) {
        val app = vm.gemApp
        when {
            s.gemGenres.isEmpty() -> if (!s.gemIntroDismissed) GemIntro(vm)
            app != null -> GemCard(vm, app)
            vm.gemEmpty -> GemDry(vm)
        }
    }
}

@Composable
private fun GemIntro(vm: MainViewModel) {
    val cs = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = cs.tertiaryContainer, contentColor = cs.onTertiaryContainer) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).background(cs.onTertiaryContainer.copy(.12f), MaterialShapes.Gem.toShape()), contentAlignment = Alignment.Center) {
                    Icon(Sym.DiamondFilled, null, Modifier.size(28.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(stringResource(R.string.gem_title), style = MaterialTheme.typography.titleLargeEmphasized)
                    Text(stringResource(R.string.gem_intro_tagline), style = MaterialTheme.typography.labelLarge, color = cs.onTertiaryContainer.copy(.75f))
                }
            }
            Text(stringResource(R.string.gem_intro_body), Modifier.padding(top = 14.dp), style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button({ vm.haptic(H.MEDIUM); vm.genrePicker = true }, shapes = ButtonDefaults.shapes()) {
                    Icon(Sym.Tune, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.gem_pick_genres))
                }
                TextButton(vm::dismissGemIntro) { Text(stringResource(R.string.root_not_now)) }
            }
        }
    }
}

@Composable
private fun GemDry(vm: MainViewModel) {
    val cs = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = cs.surfaceContainerHigh) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Sym.Diamond, null, tint = cs.primary)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.gem_dry), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton({ vm.genrePicker = true }) { Text(stringResource(R.string.gem_add_genres)) }
        }
    }
}

/** This week's gem: on its icon's own color like the hero cards, with the trial controls for whatever state it is in. */
@Composable
private fun GemCard(vm: MainViewModel, app: AppItem) {
    val s = LocalS.current; val d = LocalD.current; val cs = MaterialTheme.colorScheme; val ctx = LocalContext.current
    val fx = MaterialTheme.motionScheme.slowEffectsSpec<Color>()
    val (bg0, fg0) = iconColor(app)?.let { tonal(it) } ?: (cs.primaryContainer to cs.onPrimaryContainer)
    val bg by animateColorAsState(bg0, fx, label = "gbg"); val fg by animateColorAsState(fg0, fx, label = "gfg")
    val now = rememberNow()
    val shape = RoundedCornerShape(28.dp)
    Box(Modifier.fillMaxWidth().clip(shape).springClick(shape) { vm.selectApp(app, "gem") }.background(bg)) {
        // The gem shape drifting behind the content, like the hero cards' blob
        Box(Modifier.align(Alignment.TopEnd).offset(40.dp, (-36).dp).size(170.dp).graphicsLayer { rotationZ = 18f }
            .background(fg.copy(.07f), MaterialShapes.Gem.toShape()))
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Sym.DiamondFilled, null, Modifier.size(18.dp), tint = fg)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.gem_badge).uppercase(), style = MaterialTheme.typography.labelLarge, color = fg)
                Spacer(Modifier.weight(1f))
                Text(stringResource(R.string.gem_next_in, Gems.leftLabel(Gems.nextWeekAt(now) - now)), style = MaterialTheme.typography.labelMedium, color = fg.copy(.7f))
                IconButton({ vm.haptic(H.SELECTION); vm.genrePicker = true }, Modifier.size(36.dp)) { Icon(Sym.Tune, stringResource(R.string.gem_pick_genres), Modifier.size(20.dp), tint = fg) }
            }
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(app, 64.dp, from = "gem")
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(app.name, style = MaterialTheme.typography.titleLargeEmphasized, color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOf(app.category, app.author).filter { it.isNotEmpty() && it != "Unknown" }.joinToString(" · "), style = MaterialTheme.typography.labelLarge,
                        color = fg.copy(.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(app.description, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium, color = fg.copy(.85f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            GemReasons(app, fg, now)
            Box(Modifier.padding(top = 14.dp)) { GemActions(vm, app, s, d, fg, now, ctx) }
        }
    }
}

/** Why this one: small facts that make the pick feel chosen, not random. */
@Composable
private fun GemReasons(app: AppItem, fg: Color, now: Long) {
    val days = Gems.lastRelease(app)?.let { Gems.daysBetween(it, Math.floorDiv(now, Gems.DAY_MS)) }
    val reasons = buildList {
        add(stringResource(R.string.gem_reason_hidden))
        app.stars?.takeIf { it > 0 }?.let { add(stringResource(R.string.gem_reason_stars, compactCount(it))) }
        days?.let { add(if (it <= 1) stringResource(R.string.gem_reason_updated_today) else stringResource(R.string.gem_reason_updated_days, it.toInt())) }
    }
    FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        reasons.forEach { r ->
            Surface(shape = Pill, color = fg.copy(.12f), contentColor = fg) { Text(r, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium) }
        }
    }
}

@Composable
private fun GemActions(vm: MainViewModel, app: AppItem, s: Settings, d: DataState, fg: Color, now: Long, ctx: android.content.Context) {
    val ghost = s.ghosts[app.id]
    val (state, p) = cardState(app)
    val key = when { ghost?.endsAt != null -> "running"; ghost != null -> "pending:$state"; state == CardState.INSTALLED || state == CardState.UPDATE -> "have"; else -> "offer" }
    AnimatedContent(key, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "gem") { k ->
        when {
            k == "running" -> if (ghost != null) GhostCountdown(vm, ghost, fg, now, open = { launch(ctx, ghost.pkg) })
            k.startsWith("pending") -> Column(Modifier.fillMaxWidth()) {
                when (state) {
                    CardState.DOWNLOADING -> {
                        Text(stringResource(R.string.ghost_summoning), style = MaterialTheme.typography.labelLarge, color = fg)
                        if (p <= 0f) LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp)) else LinearWavyProgressIndicator({ p / 100f }, Modifier.fillMaxWidth().padding(top = 8.dp))
                    }
                    CardState.READY -> Button({ d.readyToInstall[app.id]?.let { vm.installFile(app, it) } }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.ghost_install_now)) }
                    else -> if (ghost != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.ghost_waiting), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = fg)
                        TextButton({ vm.cancelGhost(app.id) }) { Text(stringResource(R.string.common_cancel), color = fg) }
                    }
                }
            }
            k == "have" -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Sym.CheckCircleFilled, null, Modifier.size(20.dp), tint = fg)
                Spacer(Modifier.width(8.dp))
                Text(if (app.id in s.gemsKept) stringResource(R.string.gem_kept_line) else stringResource(R.string.gem_have_line), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = fg)
                app.packageName?.let { pkg -> FilledTonalButton({ launch(ctx, s.resolvedPackageNames[app.id] ?: pkg) }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.ghost_open)) } }
            }
            k == "offer" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button({ vm.startGhost(app) }, shapes = ButtonDefaults.shapes(), colors = ButtonDefaults.buttonColors(containerColor = fg, contentColor = MaterialTheme.colorScheme.surface)) {
                    Text("👻"); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.ghost_try_week, Gems.TRIAL_DAYS))
                }
                val used = s.gem?.takeIf { it.week == Gems.week(now) }?.skips ?: 0
                if (used < Gems.SKIPS_PER_WEEK) TextButton(vm::skipGem) { Text(stringResource(R.string.gem_not_for_me), color = fg) }
            }
        }
    }
}

/** A running ghost: the wavy ring drains over the week, with Keep and Open. */
@Composable
private fun GhostCountdown(vm: MainViewModel, t: GhostTrial, fg: Color, now: Long, open: () -> Unit) {
    val left = (t.endsAt ?: now) - now
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(contentAlignment = Alignment.Center) {
            CircularWavyProgressIndicator({ Gems.progressLeft(t, now) }, Modifier.size(44.dp), color = fg, trackColor = fg.copy(.15f))
            Text("👻", style = MaterialTheme.typography.labelLarge)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.ghost_left, Gems.leftLabel(left)), style = MaterialTheme.typography.titleSmall, color = fg)
            Text(stringResource(R.string.ghost_leaves_hint), style = MaterialTheme.typography.labelMedium, color = fg.copy(.7f), maxLines = 2)
        }
        TextButton(open) { Text(stringResource(R.string.ghost_open), color = fg) }
        Button({ vm.keepGhost(t.appId) }, shapes = ButtonDefaults.shapes(), colors = ButtonDefaults.buttonColors(containerColor = fg, contentColor = MaterialTheme.colorScheme.surface)) {
            Text(stringResource(R.string.ghost_keep))
        }
    }
}

/** Genre chips. Saving picks a fresh gem for the new taste; Turn off hides the card everywhere. */
@Composable
fun GenrePickerSheet(vm: MainViewModel) {
    val s = LocalS.current
    var picked by remember { mutableStateOf(s.gemGenres.toSet()) }
    OrionSheet({ vm.genrePicker = false }) {
        val close = LocalSheetClose.current
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
            Icon(Sym.DiamondFilled, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.tertiary)
            Text(stringResource(R.string.gem_genres_title), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.gem_genres_body), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Gems.GENRES.forEach { g ->
                    val on = g in picked
                    val check: (@Composable () -> Unit)? = if (on) { { Icon(Sym.Check, null, Modifier.size(FilterChipDefaults.IconSize)) } } else null
                    FilterChip(on, { vm.haptic(H.SELECTION); picked = if (on) picked - g else picked + g }, { Text(genreLabel(g)) }, leadingIcon = check)
                }
            }
            CtaButton(stringResource(R.string.gem_find_mine), { vm.setGemGenres(Gems.GENRES.filter { it in picked }); close() }, Modifier.padding(top = 20.dp),
                Sym.Diamond, enabled = picked.isNotEmpty())
            if (s.gemGenres.isNotEmpty()) TextButton({ vm.turnOffGem(); close() }, Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp)) {
                Text(stringResource(R.string.gem_turn_off))
            }
        }
    }
}

/** Localized chip label; the stored value stays the catalog's English category so matching never depends on the UI language. */
@Composable
private fun genreLabel(g: String) = stringResource(when (g) {
    "Media" -> R.string.gem_genre_media; "Music" -> R.string.gem_genre_music; "Productivity" -> R.string.gem_genre_productivity
    "Customization" -> R.string.gem_genre_customization; "Privacy" -> R.string.gem_genre_privacy; "Social" -> R.string.gem_genre_social
    "Development" -> R.string.gem_genre_development; "Reading" -> R.string.gem_genre_reading; "Games" -> R.string.gem_genre_games
    "Anime" -> R.string.gem_genre_anime; "Health" -> R.string.gem_genre_health; "Education" -> R.string.gem_genre_education
    "Browsers" -> R.string.gem_genre_browsers; else -> R.string.gem_genre_utility
})

/** On the app's own page: the countdown for a ghost, or the offer for this week's gem. */
@Composable
fun GhostDetailBanner(vm: MainViewModel, app: AppItem, modifier: Modifier = Modifier) {
    val s = LocalS.current; val cs = MaterialTheme.colorScheme; val ctx = LocalContext.current
    val ghost = s.ghosts[app.id]
    val isGem = vm.gemApp?.id == app.id
    val (state, _) = cardState(app)
    val installed = state == CardState.INSTALLED || state == CardState.UPDATE
    if (ghost == null && !(isGem && !installed && state == CardState.NONE)) return
    val now = rememberNow()
    Surface(modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 16.dp), shape = RoundedCornerShape(24.dp), color = cs.tertiaryContainer, contentColor = cs.onTertiaryContainer) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Sym.DiamondFilled, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text((if (ghost != null) stringResource(R.string.ghost_badge) else stringResource(R.string.gem_badge)).uppercase(), style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.height(10.dp))
            when {
                ghost?.endsAt != null -> GhostCountdown(vm, ghost, cs.onTertiaryContainer, now, open = { launch(ctx, ghost.pkg) })
                ghost != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.ghost_waiting), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton({ vm.cancelGhost(app.id) }) { Text(stringResource(R.string.common_cancel)) }
                }
                else -> {
                    Text(stringResource(R.string.gem_detail_offer, Gems.TRIAL_DAYS), style = MaterialTheme.typography.bodyMedium)
                    Button({ vm.startGhost(app) }, modifier = Modifier.padding(top = 12.dp), shapes = ButtonDefaults.shapes()) {
                        Text("👻"); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.ghost_try_week, Gems.TRIAL_DAYS))
                    }
                }
            }
        }
    }
}

/** My Apps: every running ghost with its time left, so none ends by surprise. */
@Composable
fun GhostStrip(vm: MainViewModel) {
    val s = LocalS.current; val cs = MaterialTheme.colorScheme
    val running = s.ghosts.values.filter { it.endsAt != null }.sortedBy { it.endsAt }
    if (running.isEmpty()) return
    val now = rememberNow()
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        Text(stringResource(R.string.ghost_strip_title), Modifier.padding(start = 4.dp, bottom = 6.dp), style = MaterialTheme.typography.titleMedium)
        running.forEachIndexed { i, t ->
            val app = vm.findAnyApp(t.appId)
            SegmentedListItem({ app?.let { vm.selectApp(it, "ghosts") } }, ListItemDefaults.segmentedShapes(i, running.size),
                colors = ListItemDefaults.segmentedColors(containerColor = cs.tertiaryContainer, contentColor = cs.onTertiaryContainer, supportingContentColor = cs.onTertiaryContainer.copy(.75f)),
                leadingContent = {
                    Box(contentAlignment = Alignment.Center) {
                        CircularWavyProgressIndicator({ Gems.progressLeft(t, now) }, Modifier.size(48.dp), color = cs.onTertiaryContainer, trackColor = cs.onTertiaryContainer.copy(.15f))
                        app?.let { AppIcon(it, 32.dp) } ?: Text("👻")
                    }
                },
                supportingContent = { Text(stringResource(R.string.ghost_left, Gems.leftLabel((t.endsAt ?: now) - now))) },
                trailingContent = { FilledTonalButton({ vm.keepGhost(t.appId) }, shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.SmallContentPadding) { Text(stringResource(R.string.ghost_keep)) } },
            ) { Text(t.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** The week is over and Orion couldn't remove it on its own: the pilot decides. */
@Composable
fun GhostEndedDialog(vm: MainViewModel, t: GhostTrial) {
    AlertDialog({ vm.ghostEnded = null }, icon = { Text("👻", style = MaterialTheme.typography.headlineMedium) },
        title = { Text(stringResource(R.string.ghost_ended_title, t.name)) },
        text = { Text(stringResource(R.string.ghost_ended_dialog)) },
        confirmButton = { Button({ vm.endGhost(t, keep = true) }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.ghost_keep_it)) } },
        dismissButton = { TextButton({ vm.endGhost(t, keep = false) }) { Text(stringResource(R.string.ghost_remove)) } })
}
