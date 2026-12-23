package com.zzzlew.domain.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record PasswordResetDTO(
        @NotBlank @Email @Size(max = 254) String email,
        @JsonProperty("reset_token") @NotBlank @Pattern(regexp = "[a-f0-9]{64}") String resetToken,
        @NotBlank @Size(min = 8, max = 128) String password,
        @JsonProperty("confirm_password") @NotBlank @Size(min = 8, max = 128) String confirmPassword
) {
}
