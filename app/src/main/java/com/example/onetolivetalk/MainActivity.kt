package com.example.onetolivetalk

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.onetolivetalk.data.model.CallState
import com.example.onetolivetalk.ui.screens.CallScreen
import com.example.onetolivetalk.ui.screens.HomeScreen
import com.example.onetolivetalk.ui.theme.OneToLiveTalkTheme
import com.example.onetolivetalk.ui.viewmodel.CallViewModel
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.rememberMultiplePermissionsState

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            OneToLiveTalkTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    VoiceChatApp()
                }
            }
        }
    }
}

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun VoiceChatApp() {
    val viewModel: CallViewModel = viewModel()
    val callState by viewModel.callState.collectAsState()
    val isMuted by viewModel.isMuted.collectAsState()
    val currentRoomId by viewModel.currentRoomId.collectAsState()

    // --- UPDATED PERMISSION LOGIC ---
    // We create a list that adapts to the user's Android version
    val permissionsToRequest = remember {
        mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.MODIFY_AUDIO_SETTINGS
        ).apply {
            // Only ask for Notification permission on Android 13 (Tiramisu) and newer
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val permissionsState = rememberMultiplePermissionsState(
        permissions = permissionsToRequest
    )

    LaunchedEffect(Unit) {
        if (!permissionsState.allPermissionsGranted) {
            permissionsState.launchMultiplePermissionRequest()
        }
    }

    when (callState) {
        is CallState.Idle -> {
            HomeScreen(
                onCreateRoom = {
                    if (permissionsState.allPermissionsGranted) {
                        viewModel.createRoom()
                    } else {
                        permissionsState.launchMultiplePermissionRequest()
                    }
                },
                onJoinRoom = { roomId ->
                    if (permissionsState.allPermissionsGranted) {
                        viewModel.joinRoom(roomId)
                    } else {
                        permissionsState.launchMultiplePermissionRequest()
                    }
                }
            )
        }
        is CallState.Connecting,
        is CallState.Connected -> {
            CallScreen(
                callState = callState,
                isMuted = isMuted,
                roomId = currentRoomId,
                onMuteToggle = { viewModel.toggleMute() },
                onEndCall = { viewModel.endCall() }
            )
        }
        is CallState.Disconnected -> {
            // Show disconnected state briefly before returning to home
            ErrorScreen(
                message = "Call Disconnected",
                onDismiss = { viewModel.endCall() }
            )
        }
        is CallState.Error -> {
            // Show error message before returning to home
            ErrorScreen(
                message = (callState as CallState.Error).message,
                onDismiss = { viewModel.endCall() }
            )
        }
    }
}

@Composable
fun ErrorScreen(
    message: String,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF1A1A2E)),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .padding(32.dp)
                .fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = Color(0xFF16213E)
            )
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = "Error",
                    tint = Color(0xFFE94560),
                    modifier = Modifier.size(64.dp)
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "Oops!",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = message,
                    fontSize = 16.sp,
                    color = Color.White.copy(alpha = 0.8f),
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(24.dp))

                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF0F3460)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Go Back",
                        fontSize = 16.sp,
                        color = Color.White
                    )
                }
            }
        }
    }
}