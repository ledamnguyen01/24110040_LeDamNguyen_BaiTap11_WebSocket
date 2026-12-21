package vn.iotstar.websocket;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import vn.iotstar.entity.ChatConversation;
import vn.iotstar.repository.ChatConversationRepository;
import vn.iotstar.service.TokenHashUtil;

import java.security.Principal;
import java.util.Map;

@Component
public class WebSocketAuthChannelInterceptor implements ChannelInterceptor {

    public static final String ATTR_WS_ROLE = "wsRole";
    public static final String ATTR_CUSTOMER_ROOM = "customerRoomCode";
    public static final String HEADER_ROOM_CODE = "X-Room-Code";
    public static final String HEADER_CUSTOMER_TOKEN = "X-Customer-Token";

    private final ChatConversationRepository conversationRepository;

    public WebSocketAuthChannelInterceptor(ChatConversationRepository conversationRepository) {
        this.conversationRepository = conversationRepository;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }

        StompCommand command = accessor.getCommand();
        if (command == StompCommand.CONNECT) {
            handleConnect(accessor);
        } else if (command == StompCommand.SUBSCRIBE) {
            handleSubscribe(accessor);
        } else if (command == StompCommand.SEND) {
            handleSend(accessor);
        }

        return message;
    }

    private void handleConnect(StompHeaderAccessor accessor) {
        Map<String, Object> sessionAttrs = accessor.getSessionAttributes();
        String roomCode = accessor.getFirstNativeHeader(HEADER_ROOM_CODE);
        String customerToken = accessor.getFirstNativeHeader(HEADER_CUSTOMER_TOKEN);
        boolean hasCustomerHeaders = (roomCode != null && !roomCode.isBlank())
                || (customerToken != null && !customerToken.isBlank());

        if (hasCustomerHeaders) {
            if (roomCode == null || roomCode.isBlank() || customerToken == null || customerToken.isBlank()) {
                throw new AccessDeniedException("Thiếu thông tin xác thực phòng chat khách hàng");
            }

            ChatConversation conv = conversationRepository.findByRoomCode(roomCode.trim())
                    .orElseThrow(() -> new AccessDeniedException("Phiên hỗ trợ không tồn tại"));

            if (!TokenHashUtil.matchesHashedToken(conv.getCustomerToken(), customerToken)) {
                throw new AccessDeniedException("Mã xác thực phòng chat không hợp lệ");
            }

            if (sessionAttrs != null) {
                sessionAttrs.put(ATTR_WS_ROLE, "CUSTOMER");
                sessionAttrs.put(ATTR_CUSTOMER_ROOM, conv.getRoomCode());
            }
            return;
        }

        if (isAuthenticatedAgent(accessor.getUser())) {
            if (sessionAttrs != null) {
                sessionAttrs.put(ATTR_WS_ROLE, "AGENT");
                sessionAttrs.remove(ATTR_CUSTOMER_ROOM);
            }
            return;
        }

        throw new AccessDeniedException("Thiếu thông tin xác thực phiên WebSocket");
    }

    private void handleSubscribe(StompHeaderAccessor accessor) {
        String destination = accessor.getDestination();
        if (destination == null || destination.isBlank()) {
            throw new AccessDeniedException("Đích đăng ký không hợp lệ");
        }

        if (isAgentSession(accessor)) {
            if (destination.startsWith("/topic/agent/") || destination.startsWith("/topic/conversations/")) {
                return;
            }
            throw new AccessDeniedException("Không được phép đăng ký kênh này");
        }

        String allowedRoom = getCustomerRoom(accessor);
        if (allowedRoom != null) {
            String roomTopic = "/topic/conversations/" + allowedRoom;
            String typingTopic = roomTopic + "/typing";
            if (destination.equals(roomTopic) || destination.equals(typingTopic)) {
                return;
            }
        }

        throw new AccessDeniedException("Bạn không có quyền lắng nghe kênh: " + destination);
    }

    private void handleSend(StompHeaderAccessor accessor) {
        String destination = accessor.getDestination();
        if (destination == null || destination.isBlank()) {
            throw new AccessDeniedException("Đích gửi không hợp lệ");
        }

        if (destination.startsWith("/app/agent/")) {
            if (!isAgentSession(accessor)) {
                throw new AccessDeniedException("Chỉ nhân viên CSKH mới được gửi tin nhắn từ kênh này");
            }
            return;
        }

        if (destination.startsWith("/app/customer/")) {
            String allowedRoom = getCustomerRoom(accessor);
            if (allowedRoom != null) {
                String sendDest = "/app/customer/" + allowedRoom + "/send";
                String typingDest = "/app/customer/" + allowedRoom + "/typing";
                if (destination.equals(sendDest) || destination.equals(typingDest)) {
                    return;
                }
            }
            throw new AccessDeniedException("Bạn không có quyền gửi tin nhắn tới phòng chat này");
        }

        throw new AccessDeniedException("Đích gửi không được hỗ trợ");
    }

    private boolean isAgentSession(StompHeaderAccessor accessor) {
        Map<String, Object> attrs = accessor.getSessionAttributes();
        if (attrs != null && attrs.containsKey(ATTR_WS_ROLE)) {
            return "AGENT".equals(attrs.get(ATTR_WS_ROLE));
        }
        return isAuthenticatedAgent(accessor.getUser());
    }

    private boolean isAuthenticatedAgent(Principal principal) {
        if (!(principal instanceof Authentication auth) || !auth.isAuthenticated()) {
            return false;
        }
        return auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_AGENT".equals(a.getAuthority()) || "ROLE_ADMIN".equals(a.getAuthority()));
    }

    private String getCustomerRoom(StompHeaderAccessor accessor) {
        Map<String, Object> attrs = accessor.getSessionAttributes();
        if (attrs == null) {
            return null;
        }
        if (!"CUSTOMER".equals(attrs.get(ATTR_WS_ROLE))) {
            return null;
        }
        Object room = attrs.get(ATTR_CUSTOMER_ROOM);
        return room instanceof String s ? s : null;
    }
}
