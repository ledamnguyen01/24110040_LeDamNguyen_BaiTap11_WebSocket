package vn.iotstar;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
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
import vn.iotstar.repository.ChatConversationRepository;
import vn.iotstar.repository.ChatMessageRepository;
import vn.iotstar.service.SupportChatService;
import vn.iotstar.websocket.WebSocketAuthChannelInterceptor;

import java.lang.reflect.Type;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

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
    private ChatConversationRepository conversationRepository;

    @Autowired
    private ChatMessageRepository messageRepository;

    private WebSocketStompClient stompClient;

    @BeforeEach
    void setUp() {
        messageRepository.deleteAll();
        conversationRepository.deleteAll();

        stompClient = new WebSocketStompClient(new StandardWebSocketClient());
        MappingJackson2MessageConverter converter = new MappingJackson2MessageConverter();
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        converter.setObjectMapper(mapper);
        stompClient.setMessageConverter(converter);
    }

    @Test
    void customerRealtimeChatAndTypingOverStompWebSocket() throws Exception {
        ConversationDto conv = supportChatService.startConversation(new StartConversationRequest(
                "Lê Hoàng Nam", "nam@gmail.com", "Tư vấn sản phẩm", "Mình muốn hỏi laptop."
        ));

        String wsUrl = "ws://localhost:" + port + "/ws-native";
        StompHeaders connectHeaders = new StompHeaders();
        connectHeaders.add(WebSocketAuthChannelInterceptor.HEADER_ROOM_CODE, conv.getRoomCode());
        connectHeaders.add(WebSocketAuthChannelInterceptor.HEADER_CUSTOMER_TOKEN, conv.getCustomerToken());

        StompSession session = stompClient.connectAsync(
                wsUrl,
                new WebSocketHttpHeaders(),
                connectHeaders,
                new StompSessionHandlerAdapter() {}
        ).get(5, TimeUnit.SECONDS);

        try {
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

            // Send typing event over STOMP
            session.send("/app/customer/" + conv.getRoomCode() + "/typing",
                    TypingEventDto.builder().typing(true).build());
            TypingEventDto typing = receivedTyping.get(5, TimeUnit.SECONDS);
            assertThat(typing.getSenderType()).isEqualTo(SenderType.CUSTOMER);
            assertThat(typing.getSenderName()).isEqualTo("Lê Hoàng Nam");
            assertThat(typing.isTyping()).isTrue();

            // Send real chat message over STOMP
            session.send("/app/customer/" + conv.getRoomCode() + "/send",
                    new ChatSendRequest("Cho mình hỏi mẫu laptop 16GB RAM còn hàng không?"));

            ChatMessageDto msg = receivedMsg.get(5, TimeUnit.SECONDS);
            assertThat(msg.getRoomCode()).isEqualTo(conv.getRoomCode());
            assertThat(msg.getSenderType()).isEqualTo(SenderType.CUSTOMER);
            assertThat(msg.getContent()).isEqualTo("Cho mình hỏi mẫu laptop 16GB RAM còn hàng không?");

            // Verify persisted in database (SYSTEM + initial CUSTOMER + new STOMP CUSTOMER = 3)
            var history = supportChatService.getCustomerMessages(conv.getRoomCode(), conv.getCustomerToken());
            assertThat(history).hasSize(3);
        } finally {
            session.disconnect();
        }
    }

    @Test
    void anonymousWebSocketConnectWithoutCredentialsIsRejected() {
        String wsUrl = "ws://localhost:" + port + "/ws-native";

        assertThatThrownBy(() -> stompClient.connectAsync(
                wsUrl,
                new WebSocketHttpHeaders(),
                new StompHeaders(),
                new StompSessionHandlerAdapter() {}
        ).get(5, TimeUnit.SECONDS)).isInstanceOf(Exception.class);
    }
}
