package vn.iotstar.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(
        name = "chat_conversations",
        indexes = {
                @Index(name = "idx_chat_conv_room_code", columnList = "room_code", unique = true),
                @Index(name = "idx_chat_conv_status", columnList = "status"),
                @Index(name = "idx_chat_conv_last_msg", columnList = "last_message_at")
        }
)
public class ChatConversation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "room_code", nullable = false, unique = true, length = 36)
    private String roomCode;

    @Column(name = "customer_token", nullable = false, length = 64)
    private String customerToken;

    @Column(name = "customer_name", nullable = false, columnDefinition = "nvarchar(100)")
    private String customerName;

    @Column(name = "customer_email", nullable = false, length = 120)
    private String customerEmail;

    @Column(nullable = false, columnDefinition = "nvarchar(80)")
    private String topic;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private ConversationStatus status = ConversationStatus.WAITING;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assigned_agent_id")
    private SupportUser assignedAgent;

    @Column(name = "unread_for_agent", nullable = false)
    @Builder.Default
    private int unreadForAgent = 0;

    @Column(name = "last_message_preview", columnDefinition = "nvarchar(200)")
    private String lastMessagePreview;

    @Column(name = "last_message_at", nullable = false)
    private Instant lastMessageAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void prePersist() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
        if (lastMessageAt == null) lastMessageAt = now;
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = Instant.now();
    }
}
