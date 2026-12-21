package vn.iotstar.service;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.iotstar.dto.ChatMessageDto;
import vn.iotstar.dto.ConversationDto;
import vn.iotstar.dto.StartConversationRequest;
import vn.iotstar.entity.ChatConversation;
import vn.iotstar.entity.ChatMessage;
import vn.iotstar.entity.ConversationStatus;
import vn.iotstar.entity.SenderType;
import vn.iotstar.entity.SupportUser;
import vn.iotstar.exception.ConversationClosedException;
import vn.iotstar.exception.ResourceNotFoundException;
import vn.iotstar.repository.ChatConversationRepository;
import vn.iotstar.repository.ChatMessageRepository;
import vn.iotstar.websocket.PresenceTracker;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

@Service
public class SupportChatService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final ChatConversationRepository conversationRepository;
    private final ChatMessageRepository messageRepository;
    private final SimpMessagingTemplate messagingTemplate;
    private final PresenceTracker presenceTracker;

    public SupportChatService(ChatConversationRepository conversationRepository,
                              ChatMessageRepository messageRepository,
                              SimpMessagingTemplate messagingTemplate,
                              PresenceTracker presenceTracker) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.messagingTemplate = messagingTemplate;
        this.presenceTracker = presenceTracker;
    }

    @Transactional
    public ConversationDto startConversation(StartConversationRequest request) {
        String roomCode = generateUniqueRoomCode();
        String rawCustomerToken = generateCustomerToken();
        String hashedCustomerToken = TokenHashUtil.sha256Hex(rawCustomerToken);
        String initialContent = request.getInitialMessage().trim();
        Instant now = Instant.now();

        ChatConversation conversation = ChatConversation.builder()
                .roomCode(roomCode)
                .customerToken(hashedCustomerToken)
                .customerName(request.getCustomerName().trim())
                .customerEmail(request.getCustomerEmail().trim().toLowerCase())
                .topic(request.getTopic().trim())
                .status(ConversationStatus.WAITING)
                .unreadForAgent(1)
                .lastMessagePreview(truncatePreview(initialContent))
                .lastMessageAt(now)
                .createdAt(now)
                .updatedAt(now)
                .build();

        conversation = conversationRepository.save(conversation);

        messageRepository.save(ChatMessage.builder()
                .conversation(conversation)
                .senderType(SenderType.SYSTEM)
                .senderName("Hệ thống")
                .content("Phiên hỗ trợ " + roomCode + " đã được tạo. Nhân viên CSKH sẽ kết nối trong giây lát.")
                .createdAt(now)
                .build());

        messageRepository.save(ChatMessage.builder()
                .conversation(conversation)
                .senderType(SenderType.CUSTOMER)
                .senderName(conversation.getCustomerName())
                .content(initialContent)
                .createdAt(now.plusMillis(10))
                .build());

        ConversationDto agentPayload = ConversationDto.forAgent(conversation, false);
        runAfterCommit(() -> messagingTemplate.convertAndSend("/topic/agent/conversations", agentPayload));

        ConversationDto customerPayload = ConversationDto.forCustomer(conversation, false);
        customerPayload.setCustomerToken(rawCustomerToken);
        return customerPayload;
    }

    @Transactional(readOnly = true)
    public ConversationDto getCustomerConversation(String roomCode, String customerToken) {
        ChatConversation conv = loadAndVerifyCustomerRoom(roomCode, customerToken);
        return ConversationDto.forCustomer(conv, false);
    }

    @Transactional(readOnly = true)
    public List<ChatMessageDto> getCustomerMessages(String roomCode, String customerToken) {
        ChatConversation conv = loadAndVerifyCustomerRoom(roomCode, customerToken);
        return toMessageDtos(conv);
    }

    @Transactional(readOnly = true)
    public List<ConversationDto> listConversationsForAgent(ConversationStatus status, String keyword) {
        String escaped = escapeLikeKeyword(keyword);
        return conversationRepository.searchWithAgent(status, escaped)
                .stream()
                .map(c -> ConversationDto.forAgent(c, presenceTracker.isOnline(c.getRoomCode())))
                .toList();
    }

    @Transactional(readOnly = true)
    public ConversationDto getConversationForAgent(String roomCode) {
        ChatConversation conv = findRoomOrThrow(roomCode);
        return ConversationDto.forAgent(conv, presenceTracker.isOnline(conv.getRoomCode()));
    }

    @Transactional
    public List<ChatMessageDto> getAgentMessagesAndMarkRead(String roomCode) {
        ChatConversation conv = findRoomOrThrow(roomCode);
        if (conv.getUnreadForAgent() > 0) {
            conv.setUnreadForAgent(0);
            conversationRepository.save(conv);
            ConversationDto updated = ConversationDto.forAgent(conv, presenceTracker.isOnline(conv.getRoomCode()));
            runAfterCommit(() -> messagingTemplate.convertAndSend("/topic/agent/conversations", updated));
        }
        return toMessageDtos(conv);
    }

    @Transactional
    public void markReadForAgent(String roomCode) {
        ChatConversation conv = findRoomOrThrow(roomCode);
        if (conv.getUnreadForAgent() > 0) {
            conv.setUnreadForAgent(0);
            conversationRepository.save(conv);
            ConversationDto updated = ConversationDto.forAgent(conv, presenceTracker.isOnline(conv.getRoomCode()));
            runAfterCommit(() -> messagingTemplate.convertAndSend("/topic/agent/conversations", updated));
        }
    }

    @Transactional
    public ChatMessageDto sendCustomerMessage(String roomCode, String rawContent) {
        String content = validateContent(rawContent);
        ChatConversation conv = findRoomOrThrow(roomCode);
        if (conv.getStatus() == ConversationStatus.CLOSED) {
            throw new ConversationClosedException("Phiên hỗ trợ đã kết thúc, vui lòng tạo phiên hỗ trợ mới");
        }

        Instant now = Instant.now();
        ChatMessage saved = messageRepository.save(ChatMessage.builder()
                .conversation(conv)
                .senderType(SenderType.CUSTOMER)
                .senderName(conv.getCustomerName())
                .content(content)
                .createdAt(now)
                .build());

        conv.setUnreadForAgent(conv.getUnreadForAgent() + 1);
        conv.setLastMessagePreview(truncatePreview(content));
        conv.setLastMessageAt(now);
        conversationRepository.save(conv);

        String agentName = conv.getAssignedAgent() != null ? conv.getAssignedAgent().getFullName() : null;
        ChatMessageDto msgDto = ChatMessageDto.from(saved, conv.getRoomCode(), conv.getStatus(), agentName);
        ConversationDto convDto = ConversationDto.forAgent(conv, presenceTracker.isOnline(conv.getRoomCode()));

        runAfterCommit(() -> {
            messagingTemplate.convertAndSend("/topic/conversations/" + conv.getRoomCode(), msgDto);
            messagingTemplate.convertAndSend("/topic/agent/conversations", convDto);
        });

        return msgDto;
    }

    @Transactional
    public ChatMessageDto sendAgentMessage(String roomCode, SupportUser agent, String rawContent) {
        String content = validateContent(rawContent);
        ChatConversation conv = findRoomOrThrow(roomCode);
        if (conv.getStatus() == ConversationStatus.CLOSED) {
            throw new ConversationClosedException("Phiên hỗ trợ đã đóng. Hãy mở lại phiên trước khi gửi tin nhắn.");
        }

        List<ChatMessageDto> toBroadcast = new ArrayList<>();
        Instant now = Instant.now();

        if (conv.getStatus() == ConversationStatus.WAITING || conv.getAssignedAgent() == null) {
            conv.setStatus(ConversationStatus.ACTIVE);
            conv.setAssignedAgent(agent);
            ChatMessage sysMsg = messageRepository.save(ChatMessage.builder()
                    .conversation(conv)
                    .senderType(SenderType.SYSTEM)
                    .senderName("Hệ thống")
                    .content("Nhân viên " + agent.getFullName() + " đã tiếp nhận phiên hỗ trợ.")
                    .createdAt(now)
                    .build());
            toBroadcast.add(ChatMessageDto.from(sysMsg, conv.getRoomCode(), conv.getStatus(), agent.getFullName()));
        }

        ChatMessage saved = messageRepository.save(ChatMessage.builder()
                .conversation(conv)
                .senderType(SenderType.AGENT)
                .senderName(agent.getFullName())
                .content(content)
                .createdAt(now.plusMillis(10))
                .build());

        conv.setUnreadForAgent(0);
        conv.setLastMessagePreview(truncatePreview(content));
        conv.setLastMessageAt(saved.getCreatedAt());
        conversationRepository.save(conv);

        ChatMessageDto agentMsgDto = ChatMessageDto.from(
                saved,
                conv.getRoomCode(),
                conv.getStatus(),
                conv.getAssignedAgent() != null ? conv.getAssignedAgent().getFullName() : agent.getFullName()
        );
        toBroadcast.add(agentMsgDto);

        ConversationDto convDto = ConversationDto.forAgent(conv, presenceTracker.isOnline(conv.getRoomCode()));

        runAfterCommit(() -> {
            for (ChatMessageDto dto : toBroadcast) {
                messagingTemplate.convertAndSend("/topic/conversations/" + conv.getRoomCode(), dto);
            }
            messagingTemplate.convertAndSend("/topic/agent/conversations", convDto);
        });

        return agentMsgDto;
    }

    @Transactional
    public ConversationDto assignConversation(String roomCode, SupportUser agent) {
        ChatConversation conv = findRoomOrThrow(roomCode);
        if (conv.getStatus() == ConversationStatus.CLOSED) {
            throw new ConversationClosedException("Phiên hỗ trợ đã đóng, vui lòng chọn Mở lại phiên.");
        }
        if (conv.getStatus() == ConversationStatus.ACTIVE
                && conv.getAssignedAgent() != null
                && conv.getAssignedAgent().getId().equals(agent.getId())) {
            return ConversationDto.forAgent(conv, presenceTracker.isOnline(conv.getRoomCode()));
        }

        conv.setStatus(ConversationStatus.ACTIVE);
        conv.setAssignedAgent(agent);
        conv.setUnreadForAgent(0);
        Instant now = Instant.now();

        ChatMessage sysMsg = messageRepository.save(ChatMessage.builder()
                .conversation(conv)
                .senderType(SenderType.SYSTEM)
                .senderName("Hệ thống")
                .content("Nhân viên " + agent.getFullName() + " đã tiếp nhận phiên hỗ trợ.")
                .createdAt(now)
                .build());

        conv.setLastMessageAt(now);
        conversationRepository.save(conv);

        ChatMessageDto sysDto = ChatMessageDto.from(sysMsg, conv.getRoomCode(), conv.getStatus(), agent.getFullName());
        ConversationDto convDto = ConversationDto.forAgent(conv, presenceTracker.isOnline(conv.getRoomCode()));

        runAfterCommit(() -> {
            messagingTemplate.convertAndSend("/topic/conversations/" + conv.getRoomCode(), sysDto);
            messagingTemplate.convertAndSend("/topic/agent/conversations", convDto);
        });

        return convDto;
    }

    @Transactional
    public ConversationDto closeConversation(String roomCode, SupportUser agent) {
        ChatConversation conv = findRoomOrThrow(roomCode);
        if (conv.getStatus() == ConversationStatus.CLOSED) {
            return ConversationDto.forAgent(conv, presenceTracker.isOnline(conv.getRoomCode()));
        }

        conv.setStatus(ConversationStatus.CLOSED);
        conv.setUnreadForAgent(0);
        if (conv.getAssignedAgent() == null) {
            conv.setAssignedAgent(agent);
        }
        Instant now = Instant.now();

        ChatMessage sysMsg = messageRepository.save(ChatMessage.builder()
                .conversation(conv)
                .senderType(SenderType.SYSTEM)
                .senderName("Hệ thống")
                .content("Phiên hỗ trợ đã kết thúc bởi " + agent.getFullName() + ". Cảm ơn bạn đã liên hệ!")
                .createdAt(now)
                .build());

        conv.setLastMessageAt(now);
        conversationRepository.save(conv);

        String agentName = conv.getAssignedAgent() != null ? conv.getAssignedAgent().getFullName() : agent.getFullName();
        ChatMessageDto sysDto = ChatMessageDto.from(sysMsg, conv.getRoomCode(), conv.getStatus(), agentName);
        ConversationDto convDto = ConversationDto.forAgent(conv, presenceTracker.isOnline(conv.getRoomCode()));

        runAfterCommit(() -> {
            messagingTemplate.convertAndSend("/topic/conversations/" + conv.getRoomCode(), sysDto);
            messagingTemplate.convertAndSend("/topic/agent/conversations", convDto);
        });

        return convDto;
    }

    @Transactional
    public ConversationDto reopenConversation(String roomCode, SupportUser agent) {
        ChatConversation conv = findRoomOrThrow(roomCode);
        if (conv.getStatus() == ConversationStatus.ACTIVE) {
            return ConversationDto.forAgent(conv, presenceTracker.isOnline(conv.getRoomCode()));
        }
        conv.setStatus(ConversationStatus.ACTIVE);
        conv.setAssignedAgent(agent);
        conv.setUnreadForAgent(0);
        Instant now = Instant.now();

        ChatMessage sysMsg = messageRepository.save(ChatMessage.builder()
                .conversation(conv)
                .senderType(SenderType.SYSTEM)
                .senderName("Hệ thống")
                .content("Phiên hỗ trợ đã được mở lại bởi " + agent.getFullName() + ".")
                .createdAt(now)
                .build());

        conv.setLastMessageAt(now);
        conversationRepository.save(conv);

        ChatMessageDto sysDto = ChatMessageDto.from(sysMsg, conv.getRoomCode(), conv.getStatus(), agent.getFullName());
        ConversationDto convDto = ConversationDto.forAgent(conv, presenceTracker.isOnline(conv.getRoomCode()));

        runAfterCommit(() -> {
            messagingTemplate.convertAndSend("/topic/conversations/" + conv.getRoomCode(), sysDto);
            messagingTemplate.convertAndSend("/topic/agent/conversations", convDto);
        });

        return convDto;
    }

    @Transactional(readOnly = true)
    public String getCustomerNameByRoom(String roomCode) {
        return findRoomOrThrow(roomCode).getCustomerName();
    }

    private ChatConversation loadAndVerifyCustomerRoom(String roomCode, String customerToken) {
        ChatConversation conv = findRoomOrThrow(roomCode);
        if (!TokenHashUtil.matchesHashedToken(conv.getCustomerToken(), customerToken)) {
            throw new AccessDeniedException("Bạn không có quyền truy cập phòng hỗ trợ này");
        }
        return conv;
    }

    private ChatConversation findRoomOrThrow(String roomCode) {
        if (roomCode == null || roomCode.isBlank()) {
            throw new ResourceNotFoundException("Không tìm thấy mã phòng hỗ trợ");
        }
        return conversationRepository.findByRoomCodeWithAgent(roomCode.trim())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên hỗ trợ: " + roomCode));
    }

    private List<ChatMessageDto> toMessageDtos(ChatConversation conv) {
        String agentName = conv.getAssignedAgent() != null ? conv.getAssignedAgent().getFullName() : null;
        return messageRepository.findByConversationIdOrderByCreatedAtAscIdAsc(conv.getId())
                .stream()
                .map(m -> ChatMessageDto.from(m, conv.getRoomCode(), conv.getStatus(), agentName))
                .toList();
    }

    private String validateContent(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Nội dung tin nhắn không được để trống");
        }
        String trimmed = raw.trim();
        if (trimmed.length() > 1500) {
            throw new IllegalArgumentException("Tin nhắn tối đa 1500 ký tự");
        }
        return trimmed;
    }

    private String generateUniqueRoomCode() {
        for (int i = 0; i < 10; i++) {
            byte[] bytes = new byte[3];
            SECURE_RANDOM.nextBytes(bytes);
            String candidate = "SUP-" + HexFormat.of().withUpperCase().formatHex(bytes);
            if (conversationRepository.findByRoomCode(candidate).isEmpty()) {
                return candidate;
            }
        }
        throw new IllegalStateException("Không thể sinh mã phòng hỗ trợ duy nhất");
    }

    private String generateCustomerToken() {
        byte[] bytes = new byte[24];
        SECURE_RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private String truncatePreview(String content) {
        if (content == null) return "";
        return content.length() > 180 ? content.substring(0, 177) + "..." : content;
    }

    private String escapeLikeKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        return keyword.trim()
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
