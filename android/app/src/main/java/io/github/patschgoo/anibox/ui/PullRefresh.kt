package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Pull to refresh on a phone only (0.71.0). On a TV the remote's scrolling at the top of a list reached the pull
 * indicator as a half pull that never ends (no finger lifts), so the round reload sign stayed over the Home banner
 * (user's Shield photos, 7 Dec). The TV has the sync button in the top bar instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhonePullToRefresh(refreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    if (LocalTv.current) Box(modifier, content = content)
    else PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = modifier, content = content)
}
