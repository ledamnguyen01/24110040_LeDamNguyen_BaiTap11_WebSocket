package vn.iotstar.websocket;

import org.springframework.context.event.EventListener;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import vn.iotstar.dto.PresenceEventDto;

import java.util.Map;

@Component
public class WebSocketEventListener {

    private final PresenceTracker presenceTracker;
    private final SimpMessagingTemplate messagingTemplate;

    public WebSocketEventListener(PresenceTracker presenceTracker, SimpMessagingTemplate messagingTemplate) {
        this.presenceTracker = presenceTracker;
        this.messagingTemplate = messagingTemplate;
    }

    @EventListener
    public void handleSessionConnected(SessionConnectedEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        String roomCode = extractCustomerRoom(accessor);
        String sessionId = accessor.getSessionId();
        if (roomCode != null && sessionId != null) {
            boolean becameOnline = presenceTracker.markConnected(roomCode, sessionId);
            if (becameOnline) {
                messagingTemplate.convertAndSend(
                        "/topic/agent/presence",
                        PresenceEventDto.builder().roomCode(roomCode).online(true).build()
                );
            }
        }
    }

    @EventListener
    public void handleSessionDisconnect(SessionDisconnectEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        String sessionId = accessor.getSessionId();
        String becameOfflineRoom = presenceTracker.markDisconnectedBySession(sessionId);
        if (becameOfflineRoom != null) {
            messagingTemplate.convertAndSend(
                    "/topic/agent/presence",
                    PresenceEventDto.builder().roomCode(becameOfflineRoom).online(false).build()
            );
        }
    }

    private String extractCustomerRoom(StompHeaderAccessor accessor) {
        Map<String, Object> attrs = accessor.getSessionAttributes();
        if (attrs != null && attrs.get(WebSocketAuthChannelInterceptor.ATTR_CUSTOMER_ROOM) instanceof String s) {
            return s;
        }
        Object connectMsgObj = accessor.getHeader(SimpMessageHeaderAccessor.CONNECT_MESSAGE_HEADER);
        if (connectMsgObj instanceof Message<?> connectMsg) {
            StompHeaderAccessor connectAccessor = StompHeaderAccessor.wrap(connectMsg);
            Map<String, Object> connectAttrs = connectAccessor.getSessionAttributes();
            if (connectAttrs != null && connectAttrs.get(WebSocketAuthChannelInterceptor.ATTR_CUSTOMER_ROOM) instanceof String s) {
                return s;
            }
        }
        return null;
    }
}
