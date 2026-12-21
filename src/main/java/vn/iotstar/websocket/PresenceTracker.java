package vn.iotstar.websocket;

import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class PresenceTracker {

    private final ConcurrentHashMap<String, Set<String>> roomSessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> sessionToRoom = new ConcurrentHashMap<>();

    public boolean markConnected(String roomCode, String sessionId) {
        if (roomCode == null || sessionId == null) {
            return false;
        }
        sessionToRoom.put(sessionId, roomCode);
        AtomicBoolean becameOnline = new AtomicBoolean(false);
        roomSessions.compute(roomCode, (key, existing) -> {
            Set<String> set = existing;
            if (set == null || set.isEmpty()) {
                set = ConcurrentHashMap.newKeySet();
                becameOnline.set(true);
            }
            set.add(sessionId);
            return set;
        });
        return becameOnline.get();
    }

    public String markDisconnectedBySession(String sessionId) {
        if (sessionId == null) {
            return null;
        }
        String roomCode = sessionToRoom.remove(sessionId);
        if (roomCode == null) {
            return null;
        }
        AtomicBoolean becameOffline = new AtomicBoolean(false);
        roomSessions.computeIfPresent(roomCode, (key, existing) -> {
            existing.remove(sessionId);
            if (existing.isEmpty()) {
                becameOffline.set(true);
                return null;
            }
            return existing;
        });
        return becameOffline.get() ? roomCode : null;
    }

    public boolean isOnline(String roomCode) {
        if (roomCode == null) {
            return false;
        }
        Set<String> sessions = roomSessions.get(roomCode);
        return sessions != null && !sessions.isEmpty();
    }
}
