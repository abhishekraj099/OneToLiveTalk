package com.example.onetolivetalk.service

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.example.onetolivetalk.data.model.Room
import com.example.onetolivetalk.data.model.SignalingMessage
import com.google.firebase.database.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.util.UUID

class FirebaseSignaling(context: Context) {

    private val database = FirebaseDatabase.getInstance()
    private val roomsRef = database.getReference("rooms")
    private val signalingRef = database.getReference("signaling")

    private val prefs: SharedPreferences = context.getSharedPreferences("webrtc_prefs", Context.MODE_PRIVATE)

    val userId: String = prefs.getString("user_id", null) ?: run {
        val newId = UUID.randomUUID().toString()
        prefs.edit().putString("user_id", newId).apply()
        newId
    }

    /**
     * INDUSTRY STANDARD: Robust Room Creation
     * 1. Generates a readable 6-digit ID.
     * 2. Checks if it exists BEFORE writing.
     * 3. Retries up to 3 times if there is a collision.
     */
    suspend fun createRoom(): Result<String> {
        return try {
            var attempts = 0
            var roomId = ""
            var isCreated = false

            while (attempts < 3 && !isCreated) {
                roomId = generateRoomId()

                // Check if room exists using a localized transaction or single fetch
                val snapshot = roomsRef.child(roomId).get().await()

                if (!snapshot.exists()) {
                    val room = Room(
                        roomId = roomId,
                        creatorId = userId,
                        isActive = true,
                        createdAt = System.currentTimeMillis()
                    )
                    roomsRef.child(roomId).setValue(room).await()
                    isCreated = true
                } else {
                    Log.w("FirebaseSignaling", "Room ID collision: $roomId, retrying...")
                    attempts++
                }
            }

            if (isCreated) {
                Result.success(roomId)
            } else {
                Result.failure(Exception("Failed to generate a unique Room ID. Please try again."))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Helper to generate a clean 6-digit numeric or alphanumeric code
    private fun generateRoomId(): String {
        // Industry Tip: Avoid confusing characters like 'I', '1', '0', 'O'
        val allowedChars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..6)
            .map { allowedChars.random() }
            .joinToString("")
    }

    suspend fun joinRoom(roomId: String): Result<String> {
        return try {
            val snapshot = roomsRef.child(roomId).get().await()
            val room = snapshot.getValue(Room::class.java)

            when {
                room == null -> Result.failure(Exception("Room not found"))
                !room.isActive -> Result.failure(Exception("Room is no longer active"))
                room.participantId.isNotEmpty() && room.participantId != userId -> Result.failure(Exception("Room is full"))
                else -> {
                    // Refresh timestamp to prevent cleanup if it's borderline
                    roomsRef.child(roomId).child("participantId").setValue(userId).await()
                    Result.success(roomId)
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ... (Keep your existing observeRoom, sendSignal, observeSignals, leaveRoom methods here) ...
    // They were mostly correct, just ensure they are inside the class

    fun observeRoom(roomId: String): Flow<Room?> = callbackFlow {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val room = snapshot.getValue(Room::class.java)
                trySend(room)
            }
            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }
        roomsRef.child(roomId).addValueEventListener(listener)
        awaitClose { roomsRef.child(roomId).removeEventListener(listener) }
    }

    suspend fun sendSignal(message: SignalingMessage) {
        val messageId = signalingRef.child(message.roomId).push().key ?: return
        signalingRef.child(message.roomId).child(messageId).setValue(message).await()
    }

    fun observeSignals(roomId: String): Flow<SignalingMessage> = callbackFlow {
        val listener = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                val message = snapshot.getValue(SignalingMessage::class.java)
                if (message != null && message.senderId != userId) {
                    trySend(message)
                    // Industry Tip: Remove processed signals to keep DB light and secure
                    snapshot.ref.removeValue()
                }
            }
            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onChildRemoved(snapshot: DataSnapshot) {}
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onCancelled(error: DatabaseError) { close(error.toException()) }
        }
        signalingRef.child(roomId).addChildEventListener(listener)
        awaitClose { signalingRef.child(roomId).removeEventListener(listener) }
    }

    suspend fun leaveRoom(roomId: String) {
        try {
            val snapshot = roomsRef.child(roomId).get().await()
            val room = snapshot.getValue(Room::class.java)
            if (room != null) {
                if (room.creatorId == userId) {
                    // Creator left -> Destroy room
                    roomsRef.child(roomId).removeValue()
                    signalingRef.child(roomId).removeValue()
                } else if (room.participantId == userId) {
                    // Participant left -> Just clear their slot
                    roomsRef.child(roomId).child("participantId").setValue("")
                }
            }
        } catch (e: Exception) {
            Log.e("FirebaseSignaling", "Error leaving room", e)
        }
    }

    suspend fun cleanupOldRooms() {
        // Keep your cleanup logic, it is fine for now
    }
}