package com.tiendaposs.users;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Set;

public final class UserDtos {

    private UserDtos() {
    }

    public record RoleRef(Long id, String name, String systemCode) {
    }

    /** email null = entra solo con PIN en los equipos del negocio. hasPin = tiene PIN (para entrar o autorizar). */
    public record UserDto(Long id, String fullName, String email, String phone, boolean active, boolean owner,
                          boolean locked, List<RoleRef> roles, Instant lastLoginAt, Instant createdAt, boolean hasPin,
                          /** Equipo desde el que entró con PIN la última vez (null si entró con correo o nunca). */ String lastLoginDevice) {
        public static UserDto of(User u) {
            var roles = u.getRoles().stream()
                    .map(r -> new RoleRef(r.getId(), r.getName(), r.getSystemCode() == null ? null : r.getSystemCode().name()))
                    .sorted((a, b) -> a.name().compareToIgnoreCase(b.name())).toList();
            return new UserDto(u.getId(), u.getFullName(), u.getEmail(), u.getPhone(), u.isActive(), u.isOwner(),
                    u.isLocked(), roles, u.getLastLoginAt(), u.getCreatedAt(), u.getPinHash() != null, u.getLastLoginDevice());
        }
    }

    /**
     * Dos formas de entrar: correo + contraseña (desde cualquier lugar) y/o PIN (solo en los equipos del negocio).
     * Sin correo, el PIN es obligatorio.
     */
    public record CreateUserRequest(
            @NotBlank @Size(max = 120, message = "máximo 120 caracteres") String fullName,
            @Email(message = "no es un correo válido") String email,
            String phone,
            String password,
            String pin,
            @NotNull(message = "elige al menos un rol") @Size(min = 1, message = "elige al menos un rol") Set<Long> roleIds) {
    }

    /** Alta rápida: varios empleados con el mismo rol, solo con nombre; a cada uno se le genera un PIN. */
    public record QuickCreateRequest(
            @NotNull(message = "elige al menos un rol") @Size(min = 1, message = "elige al menos un rol") Set<Long> roleIds,
            @NotNull @Size(min = 1, max = 30, message = "de 1 a 30 personas") List<@NotBlank @Size(max = 120) String> names) {
    }

    /** pin: se muestra una sola vez para entregárselo a cada persona. */
    public record QuickCreated(UserDto user, String pin) {
    }

    public record SetUserPinRequest(String pin) {
    }

    public record UpdateUserRequest(
            @NotBlank @Size(max = 120, message = "máximo 120 caracteres") String fullName,
            @Email(message = "no es un correo válido") String email,
            String phone,
            @NotNull(message = "elige al menos un rol") @Size(min = 1, message = "elige al menos un rol") Set<Long> roleIds) {
    }

    public record SetPasswordRequest(@NotBlank String password) {
    }

    public record RoleDto(Long id, String name, String description, String systemCode, boolean editable,
                          boolean deletable, List<String> permissions, long userCount) {
    }

    public record RoleRequest(
            @NotBlank @Size(max = 60, message = "máximo 60 caracteres") String name,
            @Size(max = 255, message = "máximo 255 caracteres") String description,
            Set<String> permissions) {
    }

    public record PermissionDto(String code, String group, String label) {
    }
}
