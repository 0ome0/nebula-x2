// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.armsx2.i18n.str

/**
 * Nebula X2: PS2 games with their own LAN / System Link mode, the ones the Network tab's Host/Join
 * can connect. Gathered from the XLink Kai and Wikipedia LAN lists. A region in brackets means only
 * that region's disc has the LAN mode.
 */
object LanGames {
    val show = mutableStateOf(false)

    val groups: List<Pair<String, List<String>>> = listOf(
        "lan.cat.racing" to listOf(
            "Gran Turismo 4", "Midnight Club II", "Midnight Club 3: DUB Edition (Remix)", "Jak X: Combat Racing",
            "Crash Tag Team Racing", "Juiced", "Street Racing Syndicate", "OutRun 2006: Coast 2 Coast",
            "TOCA Race Driver 2", "TOCA Race Driver 3", "Colin McRae Rally 2005 (PAL)", "MotoGP 4 (PAL)",
            "ATV Offroad Fury 2, 3, 4 (US)", "MTX Mototrax", "NASCAR Thunder 2004", "IndyCar Series 2005",
            "Ford vs. Chevy", "Hot Wheels: Stunt Track Challenge", "The Fast and the Furious",
        ),
        "lan.cat.shooter" to listOf(
            "TimeSplitters 2", "TimeSplitters: Future Perfect", "Star Wars: Battlefront", "Star Wars: Battlefront II",
            "SOCOM II", "SOCOM 3", "SOCOM: Combined Assault", "Call of Duty 2: Big Red One",
            "Splinter Cell: Pandora Tomorrow", "Splinter Cell: Chaos Theory", "Splinter Cell: Double Agent",
            "Rainbow Six: Lockdown", "Project: Snowblind", "Conflict: Global Terror", "Heroes of the Pacific",
            "Rogue Trooper", "Robotech: Invasion", "Tribes: Aerial Assault", "25 To Life (US)",
            "Greg Hastings Paintball MAX'D (US)", "Full Spectrum Warrior: Ten Hammers", "Warhammer 40,000: Fire Warrior",
        ),
        "lan.cat.action" to listOf(
            "Armored Core: Nexus", "Armored Core: Nine Breaker", "Armored Core: Last Raven (US)",
            "Godzilla: Save the Earth (US)", "Fight Club", "Urban Chaos: Riot Response", "Cyber Troopers Virtual-On (Japan)",
        ),
        "lan.cat.sports" to listOf(
            "Tony Hawk's Pro Skater 3 (US)", "Tony Hawk's Pro Skater 4", "Tony Hawk's Underground",
            "Tony Hawk's Underground 2", "Tony Hawk's American Wasteland",
        ),
        "lan.cat.other" to listOf("Twisted Metal: Black Online", "Dance Dance Revolution X", "Spy vs. Spy", "My Street"),
    )
}

@Composable
fun LanGamesDialog() {
    if (!LanGames.show.value) return
    val close = { LanGames.show.value = false }
    com.armsx2.ui.common.PadModal(key = "lan-games", onDismiss = close) {
        Surface(
            modifier = Modifier.widthIn(min = 320.dp, max = 620.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.padding(20.dp).heightIn(max = 600.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(str("lan.title"), style = MaterialTheme.typography.titleLarge)
                Text(str("lan.note"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LanGames.groups.forEach { (cat, games) ->
                    Spacer(Modifier.height(4.dp))
                    Text(str(cat), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
                    games.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                }
                Spacer(Modifier.height(4.dp))
                Text(str("lan.remote"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = close, modifier = Modifier.controllerFocusable("lan-games.close", onConfirm = close)) {
                        Text(str("translate.continue"))
                    }
                }
            }
        }
    }
}
