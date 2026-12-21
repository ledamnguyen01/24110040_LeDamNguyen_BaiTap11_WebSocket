package vn.iotstar.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import vn.iotstar.entity.ChatConversation;
import vn.iotstar.entity.ConversationStatus;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConversationDto {
    private Long id;
    private String roomCode;
    private String customerToken;
    private String customerName;
    private String customerEmail;
    private String topic;
    private ConversationStatus status;
    private String assignedAgentName;
    private String assignedAgentEmail;
    private int unreadForAgent;
    private String lastMessagePreview;
    private Instant lastMessageAt;
    private Instant createdAt;
    private boolean customerOnline;

    public static ConversationDto forAgent(ChatConversation conv, boolean customerOnline) {
        return ConversationDto.builder()
                .id(conv.getId())
                .roomCode(conv.getRoomCode())
                .customerToken(null)
                .customerName(conv.getCustomerName())
                .customerEmail(conv.getCustomerEmail())
                .topic(conv.getTopic())
                .status(conv.getStatus())
                .assignedAgentName(conv.getAssignedAgent() != null ? conv.getAssignedAgent().getFullName() : null)
                .assignedAgentEmail(conv.getAssignedAgent() != null ? conv.getAssignedAgent().getEmail() : null)
                .unreadForAgent(conv.getUnreadForAgent())
                .lastMessagePreview(conv.getLastMessagePreview())
                .lastMessageAt(conv.getLastMessageAt())
                .createdAt(conv.getCreatedAt())
                .customerOnline(customerOnline)
                .build();
    }

    public static ConversationDto forCustomer(ChatConversation conv, boolean includeToken) {
        return ConversationDto.builder()
                .id(conv.getId())
                .roomCode(conv.getRoomCode())
                .customerToken(includeToken ? conv.getCustomerToken() : null)
                .customerName(conv.getCustomerName())
                .customerEmail(conv.getCustomerEmail())
                .topic(conv.getTopic())
                .status(conv.getStatus())
                .assignedAgentName(conv.getAssignedAgent() != null ? conv.getAssignedAgent().getFullName() : null)
                .assignedAgentEmail(null)
                .unreadForAgent(0)
                .lastMessagePreview(conv.getLastMessagePreview())
                .lastMessageAt(conv.getLastMessageAt())
                .createdAt(conv.getCreatedAt())
                .customerOnline(true)
                .build();
    }
}
