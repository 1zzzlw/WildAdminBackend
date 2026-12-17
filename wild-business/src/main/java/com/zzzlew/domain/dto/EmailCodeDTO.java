package com.zzzlew.domain.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record EmailCodeDTO(@NotBlank @Email @Size(max = 254) String email) {
}
