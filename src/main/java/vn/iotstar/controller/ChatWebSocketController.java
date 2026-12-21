package vn.iotstar.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import vn.iotstar.dto.ChatSendRequest;
import vn.iotstar.dto.TypingEventDto;
import vn.iotstar.entity.SenderType;
import vn.iotstar.entity.SupportUser;
import vn.iotstar.exception.ConversationClosedException;
import vn.iotstar.exception.ResourceNotFoundException;
import vn.iotstar.service.SupportChatService;

import java.security.Principal;

@Controller
public class ChatWebSocketController {

    private static final Logger log = LoggerFactory.getLogger(ChatWebSocketController.class);

    private final SupportChatService supportChatService;
    private final SimpMessagingTemplate messagingTemplate;

    public ChatWebSocketController(SupportChatService supportChatService,
                                   SimpMessagingTemplate messagingTemplate) {
        this.supportChatService = supportChatService;
        this.messagingTemplate = messagingTemplate;
    }

    @MessageMapping("/customer/{roomCode}/send")
    public void handleCustomerMessage(@DestinationVariable String roomCode,
                                      @Payload ChatSendRequest request) {
        if (request == null || request.getContent() == null || request.getContent().isBlank()) {
            return;
        }
        supportChatService.sendCustomerMessage(roomCode, request.getContent());
    }

    @MessageMapping("/customer/{roomCode}/typing")
    public void handleCustomerTyping(@DestinationVariable String roomCode,
                                     @Payload TypingEventDto payload) {
        boolean typing = payload != null && payload.isTyping();
        String customerName = supportChatService.getCustomerNameByRoom(roomCode);
        messagingTemplate.convertAndSend(
                "/topic/conversations/" + roomCode + "/typing",
                TypingEventDto.builder()
                        .roomCode(roomCode)
                        .senderType(SenderType.CUSTOMER)
                        .senderName(customerName)
                        .typing(typing)
                        .build()
        );
    }

    @MessageMapping("/agent/{roomCode}/send")
    public void handleAgentMessage(@DestinationVariable String roomCode,
                                   @Payload ChatSendRequest request,
                                   Principal principal) {
        SupportUser agent = extractAgent(principal);
        if (request == null || request.getContent() == null || request.getContent().isBlank()) {
            return;
        }
        supportChatService.sendAgentMessage(roomCode, agent, request.getContent());
    }

    @MessageMapping("/agent/{roomCode}/typing")
    public void handleAgentTyping(@DestinationVariable String roomCode,
                                  @Payload TypingEventDto payload,
                                  Principal principal) {
        SupportUser agent = extractAgent(principal);
        boolean typing = payload != null && payload.isTyping();
        messagingTemplate.convertAndSend(
                "/topic/conversations/" + roomCode + "/typing",
                TypingEventDto.builder()
                        .roomCode(roomCode)
                        .senderType(SenderType.AGENT)
                        .senderName(agent.getFullName())
                        .typing(typing)
                        .build()
        );
    }

    @MessageExceptionHandler({ConversationClosedException.class, ResourceNotFoundException.class, IllegalArgumentException.class})
    public void handleChatBusinessException(RuntimeException ex) {
        log.debug("Bỏ qua tin nhắn WebSocket không hợp lệ: {}", ex.getMessage());
    }

    private SupportUser extractAgent(Principal principal) {
        if (principal instanceof Authentication auth && auth.getPrincipal() instanceof SupportUser user) {
            return user;
        }
        throw new AccessDeniedException("Yêu cầu đăng nhập nhân viên CSKH");
    }
}
