package app.marquee.player.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.marquee.player.Session
import app.marquee.player.core.JellyfinClient
import app.marquee.player.core.UserDto
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

private const val EXAMPLE_SERVER = "http://192.168.1.10:8096"

/** "Who's watching?": connect to the server, pick a profile, enter a password if it has one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoginScreen() {
    val scope = rememberCoroutineScope()
    var serverText by remember { mutableStateOf(Session.savedServer.orEmpty()) }
    var serverName by remember { mutableStateOf<String?>(null) }
    var users by remember { mutableStateOf<List<UserDto>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var connecting by remember { mutableStateOf(false) }
    var signInTarget by remember { mutableStateOf<SignInTarget?>(null) }

    fun connect() {
        val url = JellyfinClient.serverUrl(serverText)
        if (url == null) { error = "That doesn’t look like a server address."; return }
        connecting = true
        error = null
        scope.launch {
            val client = Session.client.copy(server = url)
            runCatching {
                val info = client.publicInfo()
                Session.setServer(url)
                serverText = url
                users = runCatching { client.publicUsers() }.getOrDefault(emptyList())
                serverName = info.serverName ?: url
            }.onFailure {
                serverName = null
                error = Session.message(it)
            }
            connecting = false
        }
    }

    LaunchedEffect(Unit) { if (serverText.isNotEmpty()) connect() }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        Wordmark(Modifier.padding(top = 40.dp))
        if (serverName != null) {
            Text("Who’s watching?", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                users.forEach { user -> ProfileTile(user) { signInTarget = SignInTarget(user) } }
                AddTile { signInTarget = SignInTarget(null) }
            }
        }
        error?.let { Text(it, color = Accent, fontSize = 13.sp) }
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(serverName?.let { "Connected to $it" } ?: "Your Jellyfin server", fontSize = 13.sp, color = Muted)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = serverText,
                    onValueChange = { serverText = it },
                    placeholder = { Text(EXAMPLE_SERVER) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onGo = { connect() }),
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = { connect() }, enabled = !connecting && serverText.isNotBlank()) {
                    Text(if (connecting) "…" else "Connect")
                }
            }
            if (serverName == null) {
                Text(
                    "The address you use to open Jellyfin in a browser, like $EXAMPLE_SERVER or https://jellyfin.example.com. Include any path after the host.",
                    fontSize = 12.sp, color = Muted,
                )
            }
        }
    }

    signInTarget?.let { target -> SignInDialog(target.user) { signInTarget = null } }
}

private data class SignInTarget(val user: UserDto?)

@Composable
private fun ProfileTile(user: UserDto, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val url = Session.client.userImageUrl(user)
        Box(Modifier.size(96.dp).clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            if (url != null) {
                RemoteImage(url, Modifier.fillMaxSize())
            } else {
                val hue = (user.name.hashCode().absoluteValue % 360).toFloat()
                Box(Modifier.fillMaxSize().background(Color.hsv(hue, 0.6f, 0.5f)), contentAlignment = Alignment.Center) {
                    Text(user.name.take(1).uppercase(), fontSize = 40.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(user.name, fontSize = 14.sp, maxLines = 1)
    }
}

@Composable
private fun AddTile(onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(96.dp).border(BorderStroke(2.dp, Color.Gray), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            Text("+", fontSize = 40.sp, color = Muted)
        }
        Text("Sign in", fontSize = 14.sp, color = Muted)
    }
}

/** Username (fixed when a profile was picked) and password. Profiles without a password sign in right away. */
@Composable
private fun SignInDialog(user: UserDto?, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf(user?.name.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun submit() {
        busy = true
        error = null
        scope.launch {
            runCatching { Session.signIn(username.trim(), password) }
                .onFailure { error = Session.message(it); busy = false }
        }
    }

    LaunchedEffect(user) { if (user != null && !user.needsPassword) submit() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(user?.name ?: "Sign in") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (user == null) {
                    OutlinedTextField(username, { username = it }, label = { Text("Username") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next))
                }
                OutlinedTextField(
                    password, { password = it }, label = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (username.isNotBlank()) submit() }),
                )
                error?.let { Text(it, color = Accent, fontSize = 13.sp) }
            }
        },
        confirmButton = { TextButton(onClick = { submit() }, enabled = !busy && username.isNotBlank()) { Text(if (busy) "Signing in…" else "Sign In") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
