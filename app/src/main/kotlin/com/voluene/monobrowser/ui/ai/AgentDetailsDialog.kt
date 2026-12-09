package com.voluene.monobrowser.ui.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.ai.agent.UserDetails
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoDialog
import com.voluene.monobrowser.ui.common.MonoTextField

/** "My details" (Settings -> AI on this device): the data the browsing agent may type into forms, once the user confirms. */
@Composable
internal fun AgentDetailsDialog(manager: TabManager, onDismiss: () -> Unit) {
    val fg = MaterialTheme.colorScheme.onBackground
    val initial = remember { manager.agentDetails.value }
    var name by remember { mutableStateOf(initial.name) }
    var email by remember { mutableStateOf(initial.email) }
    var phone by remember { mutableStateOf(initial.phone) }
    var address by remember { mutableStateOf(initial.address) }
    fun save() {
        manager.setAgentDetails(UserDetails(name, email, phone, address))
        onDismiss()
    }
    MonoDialog(onDismiss) {
        Text(stringResource(R.string.agent_details_title), color = fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.agent_details_note), color = fg.copy(alpha = 0.7f), fontSize = 12.sp, lineHeight = 16.sp)
        MonoTextField(name, { name = it }, stringResource(R.string.agent_details_name), imeAction = ImeAction.Next)
        MonoTextField(email, { email = it }, stringResource(R.string.agent_details_email), imeAction = ImeAction.Next, keyboardType = KeyboardType.Email)
        MonoTextField(phone, { phone = it }, stringResource(R.string.agent_details_phone), imeAction = ImeAction.Next, keyboardType = KeyboardType.Phone)
        MonoTextField(address, { address = it }, stringResource(R.string.agent_details_address), onDone = ::save)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoButton(stringResource(R.string.dialog_cancel), onDismiss, Modifier.weight(1f))
            MonoButton(stringResource(R.string.agent_details_save), ::save, Modifier.weight(1f), inverted = true)
        }
    }
}
