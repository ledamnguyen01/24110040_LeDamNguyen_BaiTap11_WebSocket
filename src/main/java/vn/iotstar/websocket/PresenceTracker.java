package vn.iotstar.websocket;

import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class PresenceTracker {

    private final ConcurrentHashMap<String, Set<String>> roomSessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> sessionToRoom = new ConcurrentHashMap<>();

    public boolean markConnected(String roomCode, String sessionId) {
        if (roomCode == null || sessionId == null) {
            return false;
        }
        sessionToRoom.put(sessionId, roomCode);
        Set<String> sessions = roomSessions.computeIfAbsent(roomCode, k -> ConcurrentHashMap.newKeySet());
        boolean wasEmpty = sessions.isEmpty();
        sessions.add(sessionId);
        return wasEmpty;
    }

    public String markDisconnectedBySession(String sessionId) {
        if (sessionId == null) {
            return null;
        }
        String roomCode = sessionToRoom.remove(sessionId);
        if (roomCode == null) {
            return null;
        }
        Set<String> sessions = roomSessions.get(roomCode);
        if (sessions == null) {
            return roomCode;
        }
        sessions.remove(sessionId);
        if (sessions.isEmpty()) {
            roomSessions.remove(roomCode, sessions);
            return roomCode;
        }
        return null;
    }

    public boolean isOnline(String roomCode) {
        if (roomCode == null) {
            return false;
        }
        Set<String> sessions = roomSessions.get(roomCode);
        return sessions != null && !sessions.isEmpty();
    }
}
