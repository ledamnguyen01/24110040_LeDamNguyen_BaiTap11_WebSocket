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
import vn.iotstar.entity.SupportUser;
import vn.iotstar.exception.ConversationClosedException;
import vn.iotstar.repository.ChatConversationRepository;
import vn.iotstar.repository.ChatMessageRepository;
import vn.iotstar.repository.SupportUserRepository;
import vn.iotstar.service.SupportChatService;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
    void customerConversationCreationAndTokenProtection() throws Exception {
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
        String customerToken = created.get("customerToken").asText();

        // Missing or wrong token -> 403 Forbidden (IDOR protection)
        mockMvc.perform(get("/api/support/conversations/" + roomCode))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/support/conversations/" + roomCode + "/messages")
                        .header("X-Customer-Token", "wrong-token"))
                .andExpect(status().isForbidden());

        // Valid token -> 200 OK with 2 initial messages (SYSTEM + CUSTOMER)
        mockMvc.perform(get("/api/support/conversations/" + roomCode)
                        .header("X-Customer-Token", customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerName").value("Phạm Minh Quân"))
                .andExpect(jsonPath("$.customerToken").doesNotExist());

        mockMvc.perform(get("/api/support/conversations/" + roomCode + "/messages")
                        .header("X-Customer-Token", customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].senderType").value("SYSTEM"))
                .andExpect(jsonPath("$[1].senderType").value("CUSTOMER"));
    }

    @Test
    void agentRoutesRequireAuthenticationAndFullLifecycleWorks() throws Exception {
        // Anonymous user blocked from /agent and /api/agent/**
        mockMvc.perform(get("/agent"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("http://localhost/login"));

        mockMvc.perform(get("/api/agent/conversations"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Customer opens a conversation
        var conv = supportChatService.startConversation(new StartConversationRequest(
                "Nguyễn Lan Anh", "lananh@gmail.com", "Bảo hành & Đổi trả", "Cần hỗ trợ đổi sản phẩm."
        ));
        String roomCode = conv.getRoomCode();

        // Agent lists conversations and never receives customerToken
        mockMvc.perform(get("/api/agent/conversations").with(user(testAgent)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].roomCode").value(roomCode))
                .andExpect(jsonPath("$[0].customerToken").doesNotExist())
                .andExpect(jsonPath("$[0].unreadForAgent").value(1));

        // Agent opens messages -> marks unread as 0
        mockMvc.perform(get("/api/agent/conversations/" + roomCode + "/messages").with(user(testAgent)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        mockMvc.perform(get("/api/agent/conversations/" + roomCode).with(user(testAgent)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadForAgent").value(0));

        // Agent assigns conversation -> WAITING to ACTIVE
        mockMvc.perform(post("/api/agent/conversations/" + roomCode + "/assign")
                        .with(user(testAgent))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.assignedAgentName").value("Lê Đàm Nguyên"));

        // Agent replies
        supportChatService.sendAgentMessage(roomCode, testAgent, "Chào Lan Anh, mình hỗ trợ đổi sản phẩm ngay nhé.");

        // Agent closes conversation -> CLOSED
        mockMvc.perform(post("/api/agent/conversations/" + roomCode + "/close")
                        .with(user(testAgent))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));

        // Sending a message to a closed conversation throws ConversationClosedException
        assertThatThrownBy(() -> supportChatService.sendCustomerMessage(roomCode, "Nhắn thêm khi đã đóng"))
                .isInstanceOf(ConversationClosedException.class);

        // Agent reopens conversation -> ACTIVE
        mockMvc.perform(post("/api/agent/conversations/" + roomCode + "/reopen")
                        .with(user(testAgent))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void viewsAndErrorRoutesWorkCleanly() throws Exception {
        mockMvc.perform(get("/")).andExpect(status().isOk());
        mockMvc.perform(get("/support")).andExpect(status().isOk());
        mockMvc.perform(get("/login")).andExpect(status().isOk());
        mockMvc.perform(get("/agent").with(user(testAgent))).andExpect(status().isOk());
        mockMvc.perform(get("/favicon.ico")).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/agent/conversations/NO-SUCH-ROOM").with(user(testAgent)))
                .andExpect(status().isNotFound());
    }
}
