package vn.iotstar.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ChatSendRequest {

    @NotBlank(message = "Nội dung tin nhắn không được để trống")
    @Size(max = 1500, message = "Tin nhắn tối đa 1500 ký tự")
    private String content;
}
