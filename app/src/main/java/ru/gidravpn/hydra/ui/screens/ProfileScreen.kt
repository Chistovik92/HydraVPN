package ru.gidravpn.hydra.ui.screens

import androidx.compose.ui.res.stringResource
import ru.gidravpn.hydra.R

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.gidravpn.hydra.BuildConfig
import ru.gidravpn.hydra.ui.MainViewModel
import ru.gidravpn.hydra.ui.components.Card
import ru.gidravpn.hydra.ui.components.humanBytes
import ru.gidravpn.hydra.ui.components.Label
import ru.gidravpn.hydra.ui.components.Sparkline
import ru.gidravpn.hydra.ui.components.clickableNoRipple
import ru.gidravpn.hydra.ui.theme.*
import ru.gidravpn.hydra.vpn.core.ConnectionState

private const val GITHUB_REPO = "Chistovik92/HydraVPN"
private const val WEBSITE_URL = "https://hydravpn.us"
private const val MAX_SAMPLES = 30

@Composable
fun ProfileScreen(vm: MainViewModel) {
    val state by vm.state.collectAsState()
    val server by vm.activeServer.collectAsState()
    val stats by vm.stats.collectAsState()
    val since by vm.connectedSince.collectAsState()
    val connected = state == ConnectionState.CONNECTED

    var elapsed by remember { mutableStateOf("00:00:00") }
    val downHistory = remember { mutableStateListOf<Float>() }
    val upHistory = remember { mutableStateListOf<Float>() }

    LaunchedEffect(connected) {
        var prevDown = stats.downBytes
        var prevUp = stats.upBytes
        while (true) {
            if (connected && since > 0) {
                val s = (System.currentTimeMillis() - since) / 1000
                elapsed = "%02d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60)
            } else {
                elapsed = "00:00:00"
            }
            val down = stats.downBytes
            val up = stats.upBytes
            downHistory.add((down - prevDown).coerceAtLeast(0).toFloat())
            upHistory.add((up - prevUp).coerceAtLeast(0).toFloat())
            if (downHistory.size > MAX_SAMPLES) downHistory.removeAt(0)
            if (upHistory.size > MAX_SAMPLES) upHistory.removeAt(0)
            prevDown = down
            prevUp = up
            kotlinx.coroutines.delay(1000)
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(stringResource(R.string.tab_profile), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)

        Card(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(SurfaceDim),
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Filled.Person, contentDescription = null, tint = AccentCyan) }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("HYDRA AGENT", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text("Hydra ${BuildConfig.VERSION_NAME}", color = TextMuted, fontSize = 12.sp)
                }
            }
        }

        BotAccountCard(vm)

        Card(Modifier.fillMaxWidth()) {
            Label(stringResource(R.string.profile_stats))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCell(stringResource(R.string.info_status), if (connected) stringResource(R.string.connected) else stringResource(R.string.disconnected), if (connected) Success else TextMuted, Modifier.weight(1f))
                StatCell(stringResource(R.string.info_server), server?.name ?: "—", TextPrimary, Modifier.weight(1f))
                StatCell(stringResource(R.string.profile_session), elapsed, TextPrimary, Modifier.weight(1f))
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("↓ ${humanBytes(stats.downBytes)}", color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text("↑ ${humanBytes(stats.upBytes)}", color = AccentIndigo, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(6.dp))
            Sparkline(downHistory, AccentCyan, Modifier.fillMaxWidth().height(48.dp))
            Spacer(Modifier.height(6.dp))
            Sparkline(upHistory, AccentIndigo, Modifier.fillMaxWidth().height(48.dp))
        }

        Card(Modifier.fillMaxWidth()) {
            Label(stringResource(R.string.profile_virtual_ip))
            Text(stringResource(R.string.profile_hidden), color = TextSecondary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
        }

        // 0.6.21: HWID, который уходит панелям подписок (x-hwid) — нажатие копирует.
        val hwidCtx = androidx.compose.ui.platform.LocalContext.current
        val copiedMsg = stringResource(R.string.hotspot_copied)
        Card(Modifier.fillMaxWidth().clickableNoRipple {
            hwidCtx.getSystemService(android.content.ClipboardManager::class.java)
                ?.setPrimaryClip(android.content.ClipData.newPlainText("hwid", vm.hwid))
            android.widget.Toast.makeText(hwidCtx, copiedMsg, android.widget.Toast.LENGTH_SHORT).show()
        }) {
            Label(stringResource(R.string.profile_hwid))
            Text(vm.hwid, color = TextSecondary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.profile_hwid_hint), color = TextMuted, fontSize = 11.sp)
        }

        // 0.8.7: код доступа Щ.И.Т. — только в теме Zola (внутри проверка темы), от того же публичного HWID.
        ru.gidravpn.hydra.ui.ZolaAccessCodeCard(vm)

        WebsiteCard()
        GithubCard()
    }
}

@Composable
private fun StatCell(title: String, value: String, valueColor: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, color = TextMuted, fontSize = 11.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Text(value, color = valueColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
private fun WebsiteCard() {
    val uriHandler = LocalUriHandler.current
    Card(Modifier.fillMaxWidth().clickableNoRipple { uriHandler.openUri(WEBSITE_URL) }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text(stringResource(R.string.profile_site), color = TextMuted, fontSize = 11.sp)
                Text(WEBSITE_URL.removePrefix("https://"), color = TextPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
            }
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.profile_open_site), tint = AccentCyan)
        }
    }
}

@Composable
private fun GithubCard() {
    val uriHandler = LocalUriHandler.current
    Card(Modifier.fillMaxWidth().clickableNoRipple { uriHandler.openUri("https://github.com/$GITHUB_REPO") }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text(stringResource(R.string.profile_repo), color = TextMuted, fontSize = 11.sp)
                Text(GITHUB_REPO, color = TextPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
            }
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.profile_open_github), tint = AccentCyan)
        }
    }
}

