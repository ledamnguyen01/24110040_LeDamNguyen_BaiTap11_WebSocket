package vn.iotstar.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class StartConversationRequest {

    @NotBlank(message = "Vui lòng nhập họ và tên")
    @Size(max = 100, message = "Họ và tên tối đa 100 ký tự")
    private String customerName;

    @NotBlank(message = "Vui lòng nhập email")
    @Email(message = "Email không đúng định dạng")
    @Size(max = 120, message = "Email tối đa 120 ký tự")
    private String customerEmail;

    @NotBlank(message = "Vui lòng chọn chủ đề hỗ trợ")
    @Size(max = 80, message = "Chủ đề tối đa 80 ký tự")
    private String topic;

    @NotBlank(message = "Vui lòng nhập nội dung cần hỗ trợ")
    @Size(max = 1500, message = "Tin nhắn tối đa 1500 ký tự")
    private String initialMessage;
}
