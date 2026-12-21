package vn.iotstar.controller;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vn.iotstar.dto.ChatMessageDto;
import vn.iotstar.dto.ConversationDto;
import vn.iotstar.dto.StartConversationRequest;
import vn.iotstar.service.SupportChatService;

import java.util.List;

@RestController
@RequestMapping("/api/support/conversations")
public class CustomerSupportRestController {

    private final SupportChatService supportChatService;

    public CustomerSupportRestController(SupportChatService supportChatService) {
        this.supportChatService = supportChatService;
    }

    @PostMapping
    public ResponseEntity<ConversationDto> startConversation(@Valid @RequestBody StartConversationRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(supportChatService.startConversation(request));
    }

    @GetMapping("/{roomCode}")
    public ResponseEntity<ConversationDto> getConversation(
            @PathVariable String roomCode,
            @RequestHeader(value = "X-Customer-Token", required = false) String customerToken
    ) {
        return ResponseEntity.ok(supportChatService.getCustomerConversation(roomCode, customerToken));
    }

    @GetMapping("/{roomCode}/messages")
    public ResponseEntity<List<ChatMessageDto>> getMessages(
            @PathVariable String roomCode,
            @RequestHeader(value = "X-Customer-Token", required = false) String customerToken
    ) {
        return ResponseEntity.ok(supportChatService.getCustomerMessages(roomCode, customerToken));
    }
}
