package com.example.onetolivetalk.service

import com.example.onetolivetalk.data.model.Room
import com.example.onetolivetalk.data.model.SignalType
import com.example.onetolivetalk.data.model.SignalingMessage
import com.google.firebase.database.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.util.UUID

class FirebaseSignaling {

    private val database = FirebaseDatabase.getInstance()
    private val roomsRef = database.getReference("rooms")
    private val signalingRef = database.getReference("signaling")

    val userId: String = UUID.randomUUID().toString()

    // Create a new room
    suspend fun createRoom(): String {
        val roomId = UUID.randomUUID().toString().substring(0, 6).uppercase()
        val room = Room(
            roomId = roomId,
            creatorId = userId,
            isActive = true,
            createdAt = System.currentTimeMillis()
        )

        roomsRef.child(roomId).setValue(room).await()
        return roomId
    }

    // Join an existing room
    suspend fun joinRoom(roomId: String): Boolean {
        return try {
            val snapshot = roomsRef.child(roomId).get().await()
            val room = snapshot.getValue(Room::class.java)

            if (room != null && room.participantId.isEmpty() && room.isActive) {
                roomsRef.child(roomId).child("participantId").setValue(userId).await()
                true
            } else {
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    // Listen for room updates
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

        awaitClose {
            roomsRef.child(roomId).removeEventListener(listener)
        }
    }

    // Send signaling message
    suspend fun sendSignal(message: SignalingMessage) {
        val messageId = signalingRef.child(message.roomId).push().key ?: return
        signalingRef.child(message.roomId).child(messageId).setValue(message).await()
    }

    // Listen for signaling messages
    fun observeSignals(roomId: String): Flow<SignalingMessage> = callbackFlow {
        val listener = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                val message = snapshot.getValue(SignalingMessage::class.java)
                if (message != null && message.senderId != userId) {
                    trySend(message)
                    snapshot.ref.removeValue()
                }
            }

            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onChildRemoved(snapshot: DataSnapshot) {}
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }

        signalingRef.child(roomId).addChildEventListener(listener)

        awaitClose {
            signalingRef.child(roomId).removeEventListener(listener)
        }
    }

    // Leave room
    suspend fun leaveRoom(roomId: String) {
        try {
            val snapshot = roomsRef.child(roomId).get().await()
            val room = snapshot.getValue(Room::class.java)

            if (room != null) {
                if (room.creatorId == userId) {
                    roomsRef.child(roomId).removeValue().await()
                } else {
                    roomsRef.child(roomId).child("participantId").setValue("").await()
                }
            }

            // Clean up signaling data
            signalingRef.child(roomId).removeValue().await()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}