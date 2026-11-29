package com.showseat.auth;

import com.showseat.user.AppUser;
import com.showseat.user.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record RegisterRequest(
            @NotBlank @Size(max = 100) String name,
            @NotBlank @Email @Size(max = 150) String email,
            @NotBlank @Size(min = 8, max = 72) String password) {
    }

    public record LoginRequest(@NotBlank String email, @NotBlank String password) {
    }

    public record UserDto(Long id, String name, String email, Role role) {
        public static UserDto from(AppUser u) {
            return new UserDto(u.getId(), u.getName(), u.getEmail(), u.getRole());
        }
    }

    public record AuthResponse(String token, UserDto user) {
    }
}
