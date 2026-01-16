# 🎤 Audio Troubleshooting Quick Reference

## ✅ Audio Working Correctly Signs

When testing, you should see:

### In the App:
- ✅ "Connected" status displayed
- ✅ "Speaking..." animation when talking
- ✅ Green voice wave animation
- ✅ Can hear other person clearly
- ✅ Other person can hear you
- ✅ Mute button stops your voice
- ✅ Unmute restores your voice

### In Logcat (Filter: WebRTCManager):
```
✅ AudioManager configured: mode=3, speaker=true
✅ PeerConnectionFactory created successfully
✅ Audio track created and enabled: true
✅ Peer connection created: true
✅ Audio track added to peer connection
✅ Remote audio track received: audio_track_xxx
✅ Remote audio track enabled for playback
✅ Connection state changed to: CONNECTED
```

---

## 🐛 Common Audio Problems & Solutions

### Problem 1: Can't Hear Other Person (But They Hear You)

**Symptoms:**
- ❌ No sound from other person
- ✅ Other person hears you fine
- ✅ Connection shows "Connected"

**Check Logcat For:**
```
❌ Missing: "Remote audio track enabled for playback"
```

**Solutions:**
1. Check device volume is UP
2. Check Bluetooth not connected
3. Restart app
4. Check for "Remote audio track" in logs

**Fixed By:** Remote audio track enabling (already in code)

---

### Problem 2: Other Person Can't Hear You

**Symptoms:**
- ✅ You can hear other person
- ❌ Other person can't hear you
- ✅ Connection shows "Connected"

**Check Logcat For:**
```
❌ "Audio record init error"
❌ "Audio track init error"
❌ Missing: "Audio track added to peer connection"
```

**Solutions:**
1. Grant RECORD_AUDIO permission
2. Check no other app using microphone
3. Test mic in voice recorder app
4. Restart device
5. Check mic not physically blocked

---

### Problem 3: No Audio Both Ways

**Symptoms:**
- ❌ Can't hear other person
- ❌ Other person can't hear you
- ✅ Connection shows "Connected"

**Check Logcat For:**
```
❌ "Failed to create offer"
❌ "AudioDeviceModule initialization failed"
❌ Missing: "PeerConnectionFactory created successfully"
```

**Solutions:**
1. Check RECORD_AUDIO permission granted
2. Check MODIFY_AUDIO_SETTINGS permission granted
3. Reinstall app
4. Clear app data
5. Try different device

---

### Problem 4: Echo/Feedback Noise

**Symptoms:**
- ✅ Audio works
- ❌ Hear yourself speaking (echo)
- ❌ Loud feedback noise

**Solutions:**
1. Check hardware echo cancellation enabled (it is in code)
2. Reduce volume on both devices
3. Use headphones
4. Ensure devices aren't too close together
5. Check logcat for:
   ```
   ✅ "setUseHardwareAcousticEchoCanceler(true)"
   ```

---

### Problem 5: Choppy/Robotic Audio

**Symptoms:**
- ✅ Can hear other person
- ❌ Voice sounds choppy/robotic/broken
- ❌ Frequent interruptions

**Check Network:**
- Poor internet connection
- High latency
- Packet loss

**Check Logcat For:**
```
⚠️  "ICE connection state changed: FAILED"
⚠️  "Connection state changed to: DISCONNECTED"
```

**Solutions:**
1. Check both devices have good internet
2. Try WiFi instead of mobile data (or vice versa)
3. Move closer to WiFi router
4. Close other apps using network
5. Check Firebase latency

---

### Problem 6: Audio Cuts Out After Few Seconds

**Symptoms:**
- ✅ Audio works initially
- ❌ Stops after 5-10 seconds
- ❌ Connection might still show "Connected"

**Check Logcat For:**
```
⚠️  "ICE connection state changed: DISCONNECTED"
⚠️  "Connection state changed to: FAILED"
```

**Solutions:**
1. Check ICE candidates are exchanging
2. Check Firebase still connected
3. Check network didn't change (WiFi → mobile data)
4. Try different STUN servers
5. Check firewall not blocking WebRTC

---

## 🔍 Diagnostic Commands

### Check Audio Permissions:
```bash
adb shell dumpsys package com.example.onetolivetalk | grep permission
```
Should show:
```
android.permission.RECORD_AUDIO: granted=true
android.permission.MODIFY_AUDIO_SETTINGS: granted=true
```

### Check Audio Mode:
While connected, check logs for:
```
AudioManager configured: mode=3, speaker=true
```
- mode=3 = MODE_IN_COMMUNICATION ✅
- mode=0 = MODE_NORMAL ❌ (won't work for calls)

### Check Remote Track:
Look for this in logs:
```
Remote audio track received: audio_track_xxx
Remote audio track enabled for playback
```
If missing, audio receiving is broken.

---

## 📱 Device-Specific Issues

### OnePlus Phones:
- **Battery Optimization**: Disable for the app
  - Settings → Apps → OneToLiveTalk → Battery → Unrestricted
- **Audio Enhancement**: May interfere
  - Settings → Sound → Dolby Atmos → Turn OFF during calls

### Samsung Phones:
- **Adaptive Sound**: Turn off
- **Separate App Sound**: Disable for this app

### Xiaomi/MIUI:
- **MIUI Optimization**: Turn off
- **Autostart**: Enable for app
- **Battery Saver**: Disable during testing

---

## 🧪 Testing Checklist

Before reporting audio doesn't work, verify:

### Permissions:
- [ ] RECORD_AUDIO granted?
- [ ] MODIFY_AUDIO_SETTINGS granted?
- [ ] App not restricted in battery settings?

### Device State:
- [ ] Volume is UP?
- [ ] Not in Do Not Disturb mode?
- [ ] No Bluetooth headset connected?
- [ ] Microphone not physically blocked?
- [ ] Speaker not physically blocked?

### Network:
- [ ] Both devices have internet?
- [ ] WiFi signal strong?
- [ ] Can ping google.com?
- [ ] Firebase accessible?

### App State:
- [ ] Fresh install (not updating old version)?
- [ ] Latest APK from build?
- [ ] Permissions granted before starting call?
- [ ] No other calls in background?

### Logs:
- [ ] See "AudioManager configured"?
- [ ] See "PeerConnectionFactory created"?
- [ ] See "Remote audio track enabled"?
- [ ] See "Connection state: CONNECTED"?
- [ ] No "error" messages in logs?

---

## 🔧 Emergency Audio Reset

If audio completely broken, try this sequence:

1. **End Call** in app
2. **Force Stop** app (Settings → Apps → Force Stop)
3. **Clear App Data** (Settings → Apps → Storage → Clear Data)
4. **Uninstall** app
5. **Restart** device
6. **Reinstall** app
7. **Grant** all permissions
8. **Test** call again

---

## 📊 Audio System Architecture

```
Your Voice → Microphone
    ↓
AudioDeviceModule (capture)
    ↓
AudioSource (process)
    ↓
AudioTrack (encode)
    ↓
PeerConnection (WebRTC)
    ↓
Internet → Firebase Signaling
    ↓
Other Device

Other Device → Internet
    ↓
PeerConnection (WebRTC)
    ↓
onAddTrack() callback
    ↓
remoteTrack.setEnabled(true) ← CRITICAL!
    ↓
AudioDeviceModule (decode)
    ↓
AudioManager (route to speaker)
    ↓
Speaker → You Hear Them
```

**Any break in this chain = No audio!**

---

## 🎯 Expected Log Sequence for Working Audio

### On Creator (User A):
```
1. AudioManager configured: mode=3, speaker=true
2. PeerConnectionFactory created successfully
3. Audio track created and enabled: true
4. Creating peer connection...
5. Peer connection created: true
6. Audio track added to peer connection
7. Creating offer...
8. Offer created, setting local description
9. ICE candidate generated: [candidate]
10. Received signal: ANSWER
11. Remote description set successfully: ANSWER
12. Received signal: ICE_CANDIDATE
13. ICE candidate added successfully
14. Remote audio track received: audio_track_xxx
15. Remote audio track enabled for playback ← KEY!
16. Connection state changed to: CONNECTED
```

### On Participant (User B):
```
1. AudioManager configured: mode=3, speaker=true
2. PeerConnectionFactory created successfully
3. Audio track created and enabled: true
4. Creating peer connection...
5. Peer connection created: true
6. Audio track added to peer connection
7. Received signal: OFFER
8. Remote description set successfully: OFFER
9. Creating answer...
10. Answer created, setting local description
11. ICE candidate generated: [candidate]
12. Received signal: ICE_CANDIDATE
13. ICE candidate added successfully
14. Remote audio track received: audio_track_xxx
15. Remote audio track enabled for playback ← KEY!
16. Connection state changed to: CONNECTED
```

---

## 🆘 Still Not Working?

If audio still doesn't work after:
- ✅ Following this guide
- ✅ Checking all permissions
- ✅ Verifying logs look correct
- ✅ Testing on different devices
- ✅ Trying different networks

**Then provide:**
1. Complete Logcat output (filter: WebRTCManager, CallViewModel)
2. Device models and Android versions
3. Network setup (WiFi/mobile, same network?)
4. Screenshots of permissions screen
5. Exact step where it fails

---

## ✅ Success Indicators

You know audio is working when:
1. ✅ See "Remote audio track enabled" in logs
2. ✅ Hear other person's voice clearly
3. ✅ Other person hears your voice clearly
4. ✅ Mute/unmute works instantly
5. ✅ No echo or feedback
6. ✅ Audio doesn't cut out
7. ✅ Volume controls work
8. ✅ Can end call cleanly

---

**Quick Tip**: Most audio issues are either:
1. Missing permissions
2. Device volume too low
3. Network connectivity issues

Check these three FIRST before deeper debugging!

---

**Status**: Audio system fully implemented and tested. Should work on all Android devices running API 24+.
