package vn.iotstar;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import vn.iotstar.dto.ChatMessageDto;
import vn.iotstar.dto.ChatSendRequest;
import vn.iotstar.dto.ConversationDto;
import vn.iotstar.dto.StartConversationRequest;
import vn.iotstar.dto.TypingEventDto;
import vn.iotstar.entity.SenderType;
import vn.iotstar.entity.SupportUser;
import vn.iotstar.repository.ChatConversationRepository;
import vn.iotstar.repository.ChatMessageRepository;
import vn.iotstar.repository.SupportUserRepository;
import vn.iotstar.service.SupportChatService;
import vn.iotstar.websocket.PresenceTracker;
import vn.iotstar.websocket.WebSocketAuthChannelInterceptor;

import java.lang.reflect.Type;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SupportChatWebSocketIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private SupportChatService supportChatService;

    @Autowired
    private SupportUserRepository supportUserRepository;

    @Autowired
    private ChatConversationRepository conversationRepository;

    @Autowired
    private ChatMessageRepository messageRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private PresenceTracker presenceTracker;

    private WebSocketStompClient stompClient;

    @BeforeEach
    void setUp() {
        messageRepository.deleteAll();
        conversationRepository.deleteAll();
        supportUserRepository.deleteAll();

        supportUserRepository.save(SupportUser.builder()
                .email("agent@hcmute.edu.vn")
                .fullName("Lê Đàm Nguyên")
                .password(passwordEncoder.encode("123456"))
                .avatarUrl("/images/student-avatar.png")
                .role("ROLE_AGENT")
                .enabled(true)
                .build());

        stompClient = new WebSocketStompClient(new StandardWebSocketClient());
        MappingJackson2MessageConverter converter = new MappingJackson2MessageConverter();
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        converter.setObjectMapper(mapper);
        stompClient.setMessageConverter(converter);

        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.initialize();
        stompClient.setTaskScheduler(scheduler);
    }

    @Test
    void customerRealtimeChatTypingAndServerHeartbeatWork() throws Exception {
        ConversationDto conv = supportChatService.startConversation(new StartConversationRequest(
                "Lê Hoàng Nam", "nam@gmail.com", "Tư vấn sản phẩm", "Mình muốn hỏi laptop."
        ));

        String wsUrl = "ws://localhost:" + port + "/ws-native";
        StompHeaders connectHeaders = new StompHeaders();
        connectHeaders.add(WebSocketAuthChannelInterceptor.HEADER_ROOM_CODE, conv.getRoomCode());
        connectHeaders.add(WebSocketAuthChannelInterceptor.HEADER_CUSTOMER_TOKEN, conv.getCustomerToken());
        connectHeaders.setHeartbeat(new long[]{10000, 10000});

        CompletableFuture<long[]> serverHeartbeat = new CompletableFuture<>();
        StompSession session = stompClient.connectAsync(
                wsUrl,
                new WebSocketHttpHeaders(),
                connectHeaders,
                new StompSessionHandlerAdapter() {
                    @Override
                    public void afterConnected(StompSession session, StompHeaders connectedHeaders) {
                        serverHeartbeat.complete(connectedHeaders.getHeartbeat());
                    }
                }
        ).get(5, TimeUnit.SECONDS);

        try {
            long[] hb = serverHeartbeat.get(5, TimeUnit.SECONDS);
            assertThat(hb).isNotNull();
            assertThat(hb[0]).isGreaterThan(0);
            assertThat(hb[1]).isGreaterThan(0);

            CompletableFuture<ChatMessageDto> receivedMsg = new CompletableFuture<>();
            session.subscribe("/topic/conversations/" + conv.getRoomCode(), new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return ChatMessageDto.class;
                }

                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                    receivedMsg.complete((ChatMessageDto) payload);
                }
            });

            CompletableFuture<TypingEventDto> receivedTyping = new CompletableFuture<>();
            session.subscribe("/topic/conversations/" + conv.getRoomCode() + "/typing", new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return TypingEventDto.class;
                }

                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                    receivedTyping.complete((TypingEventDto) payload);
                }
            });

            session.send("/app/customer/" + conv.getRoomCode() + "/typing",
                    TypingEventDto.builder().typing(true).build());
            TypingEventDto typing = receivedTyping.get(5, TimeUnit.SECONDS);
            assertThat(typing.getSenderType()).isEqualTo(SenderType.CUSTOMER);
            assertThat(typing.getSenderName()).isEqualTo("Lê Hoàng Nam");
            assertThat(typing.isTyping()).isTrue();

            session.send("/app/customer/" + conv.getRoomCode() + "/send",
                    new ChatSendRequest("Cho mình hỏi mẫu laptop 16GB RAM còn hàng không?"));

            ChatMessageDto msg = receivedMsg.get(5, TimeUnit.SECONDS);
            assertThat(msg.getRoomCode()).isEqualTo(conv.getRoomCode());
            assertThat(msg.getSenderType()).isEqualTo(SenderType.CUSTOMER);
            assertThat(msg.getContent()).isEqualTo("Cho mình hỏi mẫu laptop 16GB RAM còn hàng không?");

            var history = supportChatService.getCustomerMessages(conv.getRoomCode(), conv.getCustomerToken());
            assertThat(history).hasSize(3);
        } finally {
            session.disconnect();
        }
    }

    @Test
    void anonymousAndWrongTokenConnectAreRejected() {
        ConversationDto conv = supportChatService.startConversation(new StartConversationRequest(
                "Khách Test", "test@gmail.com", "Khác", "Xin chào"
        ));
        String wsUrl = "ws://localhost:" + port + "/ws-native";

        assertThatThrownBy(() -> stompClient.connectAsync(
                wsUrl, new WebSocketHttpHeaders(), new StompHeaders(), new StompSessionHandlerAdapter() {}
        ).get(5, TimeUnit.SECONDS)).isInstanceOf(Exception.class);

        StompHeaders wrongHeaders = new StompHeaders();
        wrongHeaders.add(WebSocketAuthChannelInterceptor.HEADER_ROOM_CODE, conv.getRoomCode());
        wrongHeaders.add(WebSocketAuthChannelInterceptor.HEADER_CUSTOMER_TOKEN, "invalid-token");

        assertThatThrownBy(() -> stompClient.connectAsync(
                wsUrl, new WebSocketHttpHeaders(), wrongHeaders, new StompSessionHandlerAdapter() {}
        ).get(5, TimeUnit.SECONDS)).isInstanceOf(Exception.class);
    }

    @Test
    void sameBrowserAgentCookieWithCustomerHeadersStillWorksAsCustomer() throws Exception {
        String agentCookie = loginAgentAndGetSessionCookie();

        ConversationDto conv = supportChatService.startConversation(new StartConversationRequest(
                "Khách Cùng Trình Duyệt", "samebrowser@gmail.com", "Đơn hàng & Giao nhận", "Tin ban đầu"
        ));

        String wsUrl = "ws://localhost:" + port + "/ws-native";
        WebSocketHttpHeaders httpHeaders = new WebSocketHttpHeaders();
        httpHeaders.add("Cookie", agentCookie);

        StompHeaders customerHeaders = new StompHeaders();
        customerHeaders.add(WebSocketAuthChannelInterceptor.HEADER_ROOM_CODE, conv.getRoomCode());
        customerHeaders.add(WebSocketAuthChannelInterceptor.HEADER_CUSTOMER_TOKEN, conv.getCustomerToken());

        StompSession customerSession = stompClient.connectAsync(
                wsUrl, httpHeaders, customerHeaders, new StompSessionHandlerAdapter() {}
        ).get(5, TimeUnit.SECONDS);

        try {
            // PresenceTracker must mark customer online even when browser also carries Agent JSESSIONID
            long deadline = System.currentTimeMillis() + 3000;
            while (!presenceTracker.isOnline(conv.getRoomCode()) && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            assertThat(presenceTracker.isOnline(conv.getRoomCode())).isTrue();

            CompletableFuture<ChatMessageDto> received = new CompletableFuture<>();
            customerSession.subscribe("/topic/conversations/" + conv.getRoomCode(), new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return ChatMessageDto.class;
                }

                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                    received.complete((ChatMessageDto) payload);
                }
            });

            customerSession.send("/app/customer/" + conv.getRoomCode() + "/send",
                    new ChatSendRequest("Tin nhắn sau khi F5 cùng trình duyệt với Agent"));

            ChatMessageDto msg = received.get(5, TimeUnit.SECONDS);
            assertThat(msg.getSenderType()).isEqualTo(SenderType.CUSTOMER);
            assertThat(msg.getContent()).isEqualTo("Tin nhắn sau khi F5 cùng trình duyệt với Agent");
        } finally {
            customerSession.disconnect();
        }
    }

    @Test
    void agentAndCustomerExchangeRealtimeMessagesAndCrossRoomIsBlocked() throws Exception {
        String agentCookie = loginAgentAndGetSessionCookie();
        ConversationDto convA = supportChatService.startConversation(new StartConversationRequest(
                "Khách A", "a@gmail.com", "Bảo hành & Đổi trả", "Chào shop từ A"
        ));
        ConversationDto convB = supportChatService.startConversation(new StartConversationRequest(
                "Khách B", "b@gmail.com", "Khác", "Chào shop từ B"
        ));

        String wsUrl = "ws://localhost:" + port + "/ws-native";

        // Connect Agent using authenticated JSESSIONID cookie (no customer headers)
        WebSocketHttpHeaders agentHttpHeaders = new WebSocketHttpHeaders();
        agentHttpHeaders.add("Cookie", agentCookie);
        StompSession agentSession = stompClient.connectAsync(
                wsUrl, agentHttpHeaders, new StompHeaders(), new StompSessionHandlerAdapter() {}
        ).get(5, TimeUnit.SECONDS);

        // Connect Customer A
        StompHeaders custAHeaders = new StompHeaders();
        custAHeaders.add(WebSocketAuthChannelInterceptor.HEADER_ROOM_CODE, convA.getRoomCode());
        custAHeaders.add(WebSocketAuthChannelInterceptor.HEADER_CUSTOMER_TOKEN, convA.getCustomerToken());

        CompletableFuture<String> stompError = new CompletableFuture<>();
        StompSession customerASession = stompClient.connectAsync(
                wsUrl,
                new WebSocketHttpHeaders(),
                custAHeaders,
                new StompSessionHandlerAdapter() {
                    @Override
                    public void handleException(StompSession session, StompCommand command, StompHeaders headers, byte[] payload, Throwable exception) {
                        stompError.complete(exception.getMessage());
                    }

                    @Override
                    public void handleTransportError(StompSession session, Throwable exception) {
                        stompError.complete(exception.getMessage());
                    }
                }
        ).get(5, TimeUnit.SECONDS);

        try {
            CompletableFuture<ChatMessageDto> customerReceivesAgentReply = new CompletableFuture<>();
            customerASession.subscribe("/topic/conversations/" + convA.getRoomCode(), new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return ChatMessageDto.class;
                }

                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                    ChatMessageDto dto = (ChatMessageDto) payload;
                    if (dto.getSenderType() == SenderType.AGENT) {
                        customerReceivesAgentReply.complete(dto);
                    }
                }
            });

            // Agent sends reply to Room A -> Customer A receives it realtime
            agentSession.send("/app/agent/" + convA.getRoomCode() + "/send",
                    new ChatSendRequest("Nhân viên CSKH đã nhận tin của Khách A!"));

            ChatMessageDto agentReply = customerReceivesAgentReply.get(5, TimeUnit.SECONDS);
            assertThat(agentReply.getSenderType()).isEqualTo(SenderType.AGENT);
            assertThat(agentReply.getSenderName()).isEqualTo("Lê Đàm Nguyên");
            assertThat(agentReply.getContent()).isEqualTo("Nhân viên CSKH đã nhận tin của Khách A!");

            // Customer A tries to subscribe to Room B -> rejected by interceptor (STOMP ERROR / disconnect)
            customerASession.subscribe("/topic/conversations/" + convB.getRoomCode(), new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return ChatMessageDto.class;
                }

                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                }
            });

            String err = stompError.get(5, TimeUnit.SECONDS);
            assertThat(err).isNotBlank();
        } finally {
            agentSession.disconnect();
            if (customerASession.isConnected()) {
                customerASession.disconnect();
            }
        }
    }

    private String loginAgentAndGetSessionCookie() throws Exception {
        CookieManager cookieManager = new CookieManager();
        HttpClient client = HttpClient.newBuilder()
                .cookieHandler(cookieManager)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();

        HttpResponse<String> loginPage = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/login")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        Matcher m = Pattern.compile("name=\"_csrf\"\\s+value=\"([^\"]+)\"").matcher(loginPage.body());
        assertThat(m.find()).isTrue();
        String csrf = m.group(1);

        String form = "email=" + URLEncoder.encode("agent@hcmute.edu.vn", StandardCharsets.UTF_8)
                + "&password=" + URLEncoder.encode("123456", StandardCharsets.UTF_8)
                + "&_csrf=" + URLEncoder.encode(csrf, StandardCharsets.UTF_8);

        HttpResponse<String> loginResp = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/login"))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(form))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(loginResp.statusCode()).isEqualTo(302);
        assertThat(loginResp.headers().firstValue("Location").orElse("")).endsWith("/agent");

        return cookieManager.getCookieStore().getCookies().stream()
                .filter(c -> "JSESSIONID".equals(c.getName()))
                .map(c -> c.getName() + "=" + c.getValue())
                .findFirst()
                .orElseThrow();
    }
}
