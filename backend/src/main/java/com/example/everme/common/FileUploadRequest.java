package com.example.everme.common;

import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.web.multipart.MultipartFile;

// 회원 이미지와 대화 음성 업로드에서 함께 사용하는 multipart 요청이다.
@Data
public class FileUploadRequest {
    // 회원 이미지나 대화 음성으로 전달받은 업로드 파일이다.
    @NotNull
    private MultipartFile file;
}
