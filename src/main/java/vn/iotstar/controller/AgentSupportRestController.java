package vn.iotstar.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import vn.iotstar.dto.ChatMessageDto;
import vn.iotstar.dto.ConversationDto;
import vn.iotstar.entity.ConversationStatus;
import vn.iotstar.entity.SupportUser;
import vn.iotstar.service.SupportChatService;

import java.util.List;

@RestController
@RequestMapping("/api/agent/conversations")
public class AgentSupportRestController {

    private final SupportChatService supportChatService;

    public AgentSupportRestController(SupportChatService supportChatService) {
        this.supportChatService = supportChatService;
    }

    @GetMapping
    public ResponseEntity<List<ConversationDto>> listConversations(
            @RequestParam(required = false) ConversationStatus status,
            @RequestParam(required = false) String q
    ) {
        return ResponseEntity.ok(supportChatService.listConversationsForAgent(status, q));
    }

    @GetMapping("/{roomCode}")
    public ResponseEntity<ConversationDto> getConversation(@PathVariable String roomCode) {
        return ResponseEntity.ok(supportChatService.getConversationForAgent(roomCode));
    }

    @GetMapping("/{roomCode}/messages")
    public ResponseEntity<List<ChatMessageDto>> getMessages(@PathVariable String roomCode) {
        return ResponseEntity.ok(supportChatService.getAgentMessagesAndMarkRead(roomCode));
    }

    @PostMapping("/{roomCode}/read")
    public ResponseEntity<Void> markRead(@PathVariable String roomCode) {
        supportChatService.markReadForAgent(roomCode);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{roomCode}/assign")
    public ResponseEntity<ConversationDto> assignConversation(@PathVariable String roomCode,
                                                              Authentication authentication) {
        SupportUser agent = (SupportUser) authentication.getPrincipal();
        return ResponseEntity.ok(supportChatService.assignConversation(roomCode, agent));
    }

    @PostMapping("/{roomCode}/close")
    public ResponseEntity<ConversationDto> closeConversation(@PathVariable String roomCode,
                                                             Authentication authentication) {
        SupportUser agent = (SupportUser) authentication.getPrincipal();
        return ResponseEntity.ok(supportChatService.closeConversation(roomCode, agent));
    }

    @PostMapping("/{roomCode}/reopen")
    public ResponseEntity<ConversationDto> reopenConversation(@PathVariable String roomCode,
                                                              Authentication authentication) {
        SupportUser agent = (SupportUser) authentication.getPrincipal();
        return ResponseEntity.ok(supportChatService.reopenConversation(roomCode, agent));
    }
}
