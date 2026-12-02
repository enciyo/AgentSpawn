package org.enciyo.agentspawn.ui.features.customize

import org.enciyo.agentspawn.ui.design.AppPillTabs
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import agentspawn.composeapp.generated.resources.Res
import agentspawn.composeapp.generated.resources.customize
import agentspawn.composeapp.generated.resources.customize_mcp
import agentspawn.composeapp.generated.resources.customize_skills
import agentspawn.composeapp.generated.resources.customize_skills_placeholder
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

private enum class CustomizeTab {
    Mcp,
    Skills,
}

@Composable
fun CustomizeScreen(
    modifier: Modifier = Modifier,
    viewModel: CustomizeViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val tabs = CustomizeTab.entries

    Column(
        modifier = modifier
            .widthIn(min = 200.dp, max = 720.dp)
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(Res.string.customize),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
        )
        AppPillTabs(
            tabs = tabs.map { tab ->
                when (tab) {
                    CustomizeTab.Mcp -> stringResource(Res.string.customize_mcp)
                    CustomizeTab.Skills -> stringResource(Res.string.customize_skills)
                }
            },
            selectedIndex = state.selectedTabIndex,
            onSelect = viewModel::onTabSelected,
            modifier = Modifier.align(Alignment.Start),
        )
        Spacer(modifier = Modifier.height(24.dp))
        when (tabs[state.selectedTabIndex]) {
            CustomizeTab.Mcp -> McpSection(state = state, viewModel = viewModel)
            CustomizeTab.Skills -> CustomizePlaceholder(
                message = stringResource(Res.string.customize_skills_placeholder),
            )
        }
    }
}

@Composable
private fun CustomizePlaceholder(
    message: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
