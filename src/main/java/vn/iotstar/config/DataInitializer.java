package vn.iotstar.config;

import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.iotstar.entity.ChatConversation;
import vn.iotstar.entity.ChatMessage;
import vn.iotstar.entity.ConversationStatus;
import vn.iotstar.entity.SenderType;
import vn.iotstar.entity.SupportUser;
import vn.iotstar.repository.ChatConversationRepository;
import vn.iotstar.repository.ChatMessageRepository;
import vn.iotstar.repository.SupportUserRepository;
import vn.iotstar.service.TokenHashUtil;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;

@Component
@Profile("!test")
public class DataInitializer implements CommandLineRunner {

    private final SupportUserRepository supportUserRepository;
    private final ChatConversationRepository conversationRepository;
    private final ChatMessageRepository messageRepository;
    private final PasswordEncoder passwordEncoder;

    public DataInitializer(SupportUserRepository supportUserRepository,
                           ChatConversationRepository conversationRepository,
                           ChatMessageRepository messageRepository,
                           PasswordEncoder passwordEncoder) {
        this.supportUserRepository = supportUserRepository;
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void run(String... args) {
        SupportUser agent = seedUser("agent@hcmute.edu.vn", "Lê Đàm Nguyên", "ROLE_AGENT");
        seedUser("admin@hcmute.edu.vn", "Quản trị CSKH", "ROLE_ADMIN");

        if (conversationRepository.count() == 0) {
            seedSampleConversations(agent);
        }
    }

    private SupportUser seedUser(String email, String fullName, String role) {
        return supportUserRepository.findByEmailIgnoreCase(email)
                .orElseGet(() -> supportUserRepository.save(
                        SupportUser.builder()
                                .email(email)
                                .fullName(fullName)
                                .password(passwordEncoder.encode("123456"))
                                .avatarUrl("/images/student-avatar.png")
                                .role(role)
                                .enabled(true)
                                .build()
                ));
    }

    private void seedSampleConversations(SupportUser agent) {
        Instant now = Instant.now();
        SecureRandom random = new SecureRandom();

        ChatConversation waiting = conversationRepository.save(ChatConversation.builder()
                .roomCode("SUP-1001")
                .customerToken(generateHashedToken(random))
                .customerName("Nguyễn Minh Khoa")
                .customerEmail("khoa.nm@gmail.com")
                .topic("Đơn hàng & Giao nhận")
                .status(ConversationStatus.WAITING)
                .unreadForAgent(1)
                .lastMessagePreview("Chào shop, đơn hàng #DH2026 của mình khi nào giao vậy ạ?")
                .lastMessageAt(now.minus(8, ChronoUnit.MINUTES))
                .createdAt(now.minus(8, ChronoUnit.MINUTES))
                .updatedAt(now.minus(8, ChronoUnit.MINUTES))
                .build());

        messageRepository.save(ChatMessage.builder()
                .conversation(waiting)
                .senderType(SenderType.SYSTEM)
                .senderName("Hệ thống")
                .content("Phiên hỗ trợ SUP-1001 đã được tạo. Nhân viên CSKH sẽ kết nối trong giây lát.")
                .createdAt(now.minus(8, ChronoUnit.MINUTES))
                .build());

        messageRepository.save(ChatMessage.builder()
                .conversation(waiting)
                .senderType(SenderType.CUSTOMER)
                .senderName("Nguyễn Minh Khoa")
                .content("Chào shop, đơn hàng #DH2026 của mình khi nào giao vậy ạ?")
                .createdAt(now.minus(8, ChronoUnit.MINUTES).plusSeconds(2))
                .build());

        ChatConversation active = conversationRepository.save(ChatConversation.builder()
                .roomCode("SUP-1002")
                .customerToken(generateHashedToken(random))
                .customerName("Trần Thảo Vy")
                .customerEmail("vy.tt@gmail.com")
                .topic("Bảo hành & Đổi trả")
                .status(ConversationStatus.ACTIVE)
                .assignedAgent(agent)
                .unreadForAgent(0)
                .lastMessagePreview("Mình đã tiếp nhận kiểm tra bảo hành cho bạn, bạn gửi giúp mã hóa đơn nhé.")
                .lastMessageAt(now.minus(25, ChronoUnit.MINUTES))
                .createdAt(now.minus(30, ChronoUnit.MINUTES))
                .updatedAt(now.minus(25, ChronoUnit.MINUTES))
                .build());

        messageRepository.save(ChatMessage.builder()
                .conversation(active)
                .senderType(SenderType.CUSTOMER)
                .senderName("Trần Thảo Vy")
                .content("Tai nghe mình mua tuần trước bị rè bên trái, mình cần hỗ trợ bảo hành.")
                .createdAt(now.minus(30, ChronoUnit.MINUTES))
                .build());

        messageRepository.save(ChatMessage.builder()
                .conversation(active)
                .senderType(SenderType.SYSTEM)
                .senderName("Hệ thống")
                .content("Nhân viên Lê Đàm Nguyên đã tiếp nhận phiên hỗ trợ.")
                .createdAt(now.minus(27, ChronoUnit.MINUTES))
                .build());

        messageRepository.save(ChatMessage.builder()
                .conversation(active)
                .senderType(SenderType.AGENT)
                .senderName(agent.getFullName())
                .content("Mình đã tiếp nhận kiểm tra bảo hành cho bạn, bạn gửi giúp mã hóa đơn nhé.")
                .createdAt(now.minus(25, ChronoUnit.MINUTES))
                .build());
    }

    private String generateHashedToken(SecureRandom random) {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        return TokenHashUtil.sha256Hex(HexFormat.of().formatHex(bytes));
    }
}
