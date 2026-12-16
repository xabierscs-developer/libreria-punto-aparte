package com.papeleria.auth;

import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.List;

public final class AuthModels {
  private AuthModels() {}
  public record Account(String id, String username, String name, boolean active, String role,
      List<String> permissions, boolean mustChangePassword) {}
  public record Session(Account user, OffsetDateTime expiresAt, boolean recoveryCodesNeeded) {}
  public record LoginInput(@NotBlank @Size(max=64) String username, @NotBlank @Size(max=256) String password) {}
  public record PasswordInput(@NotBlank @Size(max=256) String currentPassword,
      @NotBlank @Size(min=12,max=256) String newPassword) {}
  public record RecoveryInput(@NotBlank @Size(max=64) String username, @NotBlank @Size(max=100) String code,
      @NotBlank @Size(min=12,max=256) String newPassword) {}
  public record ConfirmPassword(@NotBlank @Size(max=256) String password) {}
  public record RecoveryCodes(List<String> codes) {}
  public record AccountInput(@NotBlank @Pattern(regexp="[a-zA-Z0-9._-]{3,64}") String username,
      @NotBlank @Size(max=100) String name, @NotBlank @Size(min=12,max=256) String password,
      @NotBlank String role, @NotNull List<String> permissions) {}
  public record AccountUpdate(@NotBlank @Size(max=100) String name, @NotNull Boolean active,
      @NotBlank String role, @NotNull List<String> permissions) {}
  public record TemporaryPassword(@NotBlank @Size(min=12,max=256) String password) {}
}
