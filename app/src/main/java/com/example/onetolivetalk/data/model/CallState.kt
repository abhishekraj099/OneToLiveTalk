package com.example.onetolivetalk.data.model

sealed class CallState {
    object Idle : CallState()
    object Connecting : CallState()
    data class Connected(val roomId: String) : CallState()
    object Disconnected : CallState()
    data class Error(val message: String) : CallState()
}

data class Room(
    val roomId: String = "",
    val creatorId: String = "",
    val participantId: String = "",
    val isActive: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

enum class SignalType {
    OFFER,
    ANSWER,
    ICE_CANDIDATE,
    LEAVE
}

data class SignalingMessage(
    val type: String = "",
    val roomId: String = "",
    val senderId: String = "",
    val data: String = ""
) {
    // Helper function to convert string to SignalType
    fun getSignalType(): SignalType {
        return try {
            SignalType.valueOf(type)
        } catch (e: Exception) {
            SignalType.LEAVE
        }
    }

    companion object {
        fun create(type: SignalType, roomId: String, senderId: String, data: String): SignalingMessage {
            return SignalingMessage(
                type = type.name,
                roomId = roomId,
                senderId = senderId,
                data = data
            )
        }
    }
}