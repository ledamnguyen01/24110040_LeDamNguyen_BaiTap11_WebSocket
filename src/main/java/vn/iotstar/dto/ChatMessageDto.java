package vn.iotstar.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import vn.iotstar.entity.ChatMessage;
import vn.iotstar.entity.ConversationStatus;
import vn.iotstar.entity.SenderType;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatMessageDto {
    private Long id;
    private String roomCode;
    private SenderType senderType;
    private String senderName;
    private String content;
    private ConversationStatus conversationStatus;
    private String assignedAgentName;
    private Instant createdAt;

    public static ChatMessageDto from(ChatMessage message, String roomCode, ConversationStatus status, String assignedAgentName) {
        return ChatMessageDto.builder()
                .id(message.getId())
                .roomCode(roomCode)
                .senderType(message.getSenderType())
                .senderName(message.getSenderName())
                .content(message.getContent())
                .conversationStatus(status)
                .assignedAgentName(assignedAgentName)
                .createdAt(message.getCreatedAt())
                .build();
    }
}
