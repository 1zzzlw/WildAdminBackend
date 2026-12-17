package com.zzzlew.domain.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UserRegisterDTO(
        @NotBlank @Size(min = 2, max = 64) String username,
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @Size(min = 8, max = 128) String password,
        @JsonProperty("confirm_password") @NotBlank @Size(min = 8, max = 128) String confirmPassword,
        @NotBlank @Pattern(regexp = "[0-9]{6}") String code
) {
}
