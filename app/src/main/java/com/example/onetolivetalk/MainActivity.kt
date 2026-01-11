package com.example.onetolivetalk

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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

    // Request audio permissions
    val permissionsState = rememberMultiplePermissionsState(
        permissions = listOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.MODIFY_AUDIO_SETTINGS
        )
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
            LaunchedEffect(Unit) {
                viewModel.endCall()
            }
        }
        is CallState.Error -> {
            // Show error and return to home
            LaunchedEffect(Unit) {
                viewModel.endCall()
            }
        }
    }
}