package vn.iotstar;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.iotstar.dto.StartConversationRequest;
import vn.iotstar.entity.ChatConversation;
import vn.iotstar.entity.SupportUser;
import vn.iotstar.exception.ConversationClosedException;
import vn.iotstar.repository.ChatConversationRepository;
import vn.iotstar.repository.ChatMessageRepository;
import vn.iotstar.repository.SupportUserRepository;
import vn.iotstar.service.SupportChatService;
import vn.iotstar.service.TokenHashUtil;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SupportChatRestIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SupportUserRepository supportUserRepository;

    @Autowired
    private ChatConversationRepository conversationRepository;

    @Autowired
    private ChatMessageRepository messageRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private SupportChatService supportChatService;

    private SupportUser testAgent;

    @BeforeEach
    void setUp() {
        messageRepository.deleteAll();
        conversationRepository.deleteAll();
        supportUserRepository.deleteAll();

        testAgent = supportUserRepository.save(SupportUser.builder()
                .email("agent@hcmute.edu.vn")
                .fullName("Lê Đàm Nguyên")
                .password(passwordEncoder.encode("123456"))
                .avatarUrl("/images/student-avatar.png")
                .role("ROLE_AGENT")
                .enabled(true)
                .build());
    }

    @Test
    void customerConversationCreationAndHashedTokenProtection() throws Exception {
        StartConversationRequest req = new StartConversationRequest(
                "Phạm Minh Quân",
                "quan@gmail.com",
                "Đơn hàng & Giao nhận",
                "Xin chào, đơn hàng của mình chưa thấy cập nhật trạng thái."
        );

        MvcResult createResult = mockMvc.perform(post("/api/support/conversations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roomCode").isNotEmpty())
                .andExpect(jsonPath("$.customerToken").isNotEmpty())
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andReturn();

        JsonNode created = objectMapper.readTree(createResult.getResponse().getContentAsString());
        String roomCode = created.get("roomCode").asText();
        String rawCustomerToken = created.get("customerToken").asText();

        // Verify stored token in DB is SHA-256 hash, not plaintext
        ChatConversation stored = conversationRepository.findByRoomCode(roomCode).orElseThrow();
        assertThat(stored.getCustomerToken()).isNotEqualTo(rawCustomerToken);
        assertThat(stored.getCustomerToken()).isEqualTo(TokenHashUtil.sha256Hex(rawCustomerToken));

        // Missing or wrong token -> 403 Forbidden (IDOR protection)
        mockMvc.perform(get("/api/support/conversations/" + roomCode))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/support/conversations/" + roomCode + "/messages")
                        .header("X-Customer-Token", "wrong-token"))
                .andExpect(status().isForbidden());

        // Valid token -> 200 OK with 2 initial messages (SYSTEM + CUSTOMER)
        mockMvc.perform(get("/api/support/conversations/" + roomCode)
                        .header("X-Customer-Token", rawCustomerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerName").value("Phạm Minh Quân"))
                .andExpect(jsonPath("$.customerToken").doesNotExist());

        mockMvc.perform(get("/api/support/conversations/" + roomCode + "/messages")
                        .header("X-Customer-Token", rawCustomerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].senderType").value("SYSTEM"))
                .andExpect(jsonPath("$[1].senderType").value("CUSTOMER"));
    }

    @Test
    void agentRoutesRequireAuthenticationAndLifecycleIsIdempotent() throws Exception {
        mockMvc.perform(get("/agent"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("http://localhost/login"));

        mockMvc.perform(get("/api/agent/conversations"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        var conv = supportChatService.startConversation(new StartConversationRequest(
                "Nguyễn Lan Anh", "lananh@gmail.com", "Bảo hành & Đổi trả", "Cần hỗ trợ đổi sản phẩm."
        ));
        String roomCode = conv.getRoomCode();

        mockMvc.perform(get("/api/agent/conversations").with(user(testAgent)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].roomCode").value(roomCode))
                .andExpect(jsonPath("$[0].customerToken").doesNotExist())
                .andExpect(jsonPath("$[0].unreadForAgent").value(1));

        mockMvc.perform(get("/api/agent/conversations/" + roomCode + "/messages").with(user(testAgent)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        mockMvc.perform(get("/api/agent/conversations/" + roomCode).with(user(testAgent)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadForAgent").value(0));

        // Assign twice -> idempotent, only 1 SYSTEM message added
        mockMvc.perform(post("/api/agent/conversations/" + roomCode + "/assign")
                        .with(user(testAgent))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.assignedAgentName").value("Lê Đàm Nguyên"));

        mockMvc.perform(post("/api/agent/conversations/" + roomCode + "/assign")
                        .with(user(testAgent))
                        .with(csrf()))
                .andExpect(status().isOk());

        assertThat(messageRepository.findAll()).hasSize(3);

        supportChatService.sendAgentMessage(roomCode, testAgent, "Chào Lan Anh, mình hỗ trợ đổi sản phẩm ngay nhé.");

        mockMvc.perform(post("/api/agent/conversations/" + roomCode + "/close")
                        .with(user(testAgent))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));

        assertThatThrownBy(() -> supportChatService.sendCustomerMessage(roomCode, "Nhắn thêm khi đã đóng"))
                .isInstanceOf(ConversationClosedException.class);

        // Reopen twice -> idempotent
        mockMvc.perform(post("/api/agent/conversations/" + roomCode + "/reopen")
                        .with(user(testAgent))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        int countAfterReopen = messageRepository.findAll().size();
        mockMvc.perform(post("/api/agent/conversations/" + roomCode + "/reopen")
                        .with(user(testAgent))
                        .with(csrf()))
                .andExpect(status().isOk());
        assertThat(messageRepository.findAll()).hasSize(countAfterReopen);
    }

    @Test
    void csrfWildcardSearchValidationAndErrorHandlingWorkProperly() throws Exception {
        var conv = supportChatService.startConversation(new StartConversationRequest(
                "Trần Văn Bình", "binh_test@gmail.com", "Thanh toán & Hóa đơn", "Hỏi về hóa đơn."
        ));

        // Missing CSRF on agent POST -> 403 Forbidden
        mockMvc.perform(post("/api/agent/conversations/" + conv.getRoomCode() + "/assign")
                        .with(user(testAgent)))
                .andExpect(status().isForbidden());

        // Invalid enum status -> 400 Bad Request (not 500)
        mockMvc.perform(get("/api/agent/conversations?status=INVALID_STATUS")
                        .with(user(testAgent)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        // Malformed JSON -> friendly 400 without exposing Jackson internals
        mockMvc.perform(post("/api/support/conversations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{bad-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", not(containsString("Jackson"))))
                .andExpect(jsonPath("$.detail", not(containsString("Unexpected character"))));

        // Validation error -> 400
        mockMvc.perform(post("/api/support/conversations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new StartConversationRequest("", "bad-email", "", ""))))
                .andExpect(status().isBadRequest());

        // Wildcard search escaping (%, \, _)
        mockMvc.perform(get("/api/agent/conversations").param("q", "%").with(user(testAgent)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(get("/api/agent/conversations").param("q", "\\").with(user(testAgent)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(get("/api/agent/conversations").param("q", "_").with(user(testAgent)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        // Views, favicon.ico (200), and 404
        mockMvc.perform(get("/")).andExpect(status().isOk());
        mockMvc.perform(get("/support")).andExpect(status().isOk());
        mockMvc.perform(get("/login")).andExpect(status().isOk());
        mockMvc.perform(get("/agent").with(user(testAgent))).andExpect(status().isOk());
        mockMvc.perform(get("/favicon.ico")).andExpect(status().isOk());
        mockMvc.perform(get("/api/agent/conversations/NO-SUCH-ROOM").with(user(testAgent)))
                .andExpect(status().isNotFound());
    }
}
