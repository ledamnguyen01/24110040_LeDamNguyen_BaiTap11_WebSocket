package vn.iotstar.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import vn.iotstar.entity.SenderType;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TypingEventDto {
    private String roomCode;
    private SenderType senderType;
    private String senderName;
    private boolean typing;
}
