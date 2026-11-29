package com.tiendaposs.auth;

import com.tiendaposs.audit.AuditService;
import com.tiendaposs.auth.AuthDtos.LoginResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Equipos del negocio autorizados y el ingreso con PIN desde ellos. */
@RestController
@RequestMapping("/api/auth")
public class PinLoginController {

    private final PinLoginService pins;
    private final RateLimiter limiter;

    public PinLoginController(PinLoginService pins, RateLimiter limiter) {
        this.pins = pins;
        this.limiter = limiter;
    }

    public record EnrollRequest(String name) {
    }

    @PostMapping("/devices")
    @PreAuthorize("hasAuthority('USUARIOS_GESTIONAR')")
    public PinLoginService.NewDevice enroll(@RequestBody(required = false) EnrollRequest r) {
        return pins.enroll(r == null ? null : r.name());
    }

    @GetMapping("/devices")
    @PreAuthorize("hasAuthority('USUARIOS_GESTIONAR')")
    public List<PinLoginService.DeviceDto> devices() {
        return pins.devices();
    }

    @DeleteMapping("/devices/{id}")
    @PreAuthorize("hasAuthority('USUARIOS_GESTIONAR')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable Long id) {
        pins.revoke(id);
    }

    public record DeviceRequest(@NotBlank String deviceToken) {
    }

    /** Pública (la usa la pantalla de ingreso): solo responde a un equipo autorizado. */
    @PostMapping("/device/staff")
    public PinLoginService.DeviceStaff staff(@Valid @RequestBody DeviceRequest r) {
        limiter.check("pin-staff", AuditService.clientIp(), 60, 60);
        return pins.staff(r.deviceToken());
    }

    public record PinLoginRequest(@NotBlank String deviceToken, @NotNull Long userId, @NotBlank String pin) {
    }

    // ---------------- Código del negocio ----------------

    @GetMapping("/team-access")
    @PreAuthorize("hasAuthority('USUARIOS_GESTIONAR')")
    public PinLoginService.TeamAccess teamAccess() {
        return pins.teamAccess();
    }

    public record TeamAccessRequest(Boolean devicesOnly, Integer idleMinutes) {
    }

    @PutMapping("/team-access")
    @PreAuthorize("hasAuthority('USUARIOS_GESTIONAR')")
    public PinLoginService.TeamAccess updateTeamAccess(@RequestBody TeamAccessRequest r) {
        return pins.updateTeamAccess(r.devicesOnly(), r.idleMinutes());
    }

    @PostMapping("/team-access/code")
    @PreAuthorize("hasAuthority('USUARIOS_GESTIONAR')")
    public PinLoginService.TeamAccess rotateCode() {
        return pins.rotateCode();
    }

    public record JoinRequest(@NotBlank(message = "escribe el código del negocio") String code, String deviceName) {
    }

    /** Pública: un equipo nuevo entra con el código del negocio. Pocos intentos por IP: el código no se puede adivinar probando. */
    @PostMapping("/join")
    public PinLoginService.JoinedDevice join(@Valid @RequestBody JoinRequest r) {
        limiter.check("pin-join", AuditService.clientIp(), 10, 900);
        return pins.join(r.code(), r.deviceName());
    }

    public record ForgotPinRequest(@NotBlank String deviceToken, @NotNull Long userId) {
    }

    @PostMapping("/pin-forgot")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void forgotPin(@Valid @RequestBody ForgotPinRequest r) {
        limiter.check("pin-forgot", Passwords.sha256(r.deviceToken()), 5, 900);
        pins.forgotPin(r.deviceToken(), r.userId());
    }

    @PostMapping("/pin-login")
    public LoginResponse login(@Valid @RequestBody PinLoginRequest r) {
        limiter.check("login", AuditService.clientIp());
        // Por equipo: aunque cambie de IP, un equipo no puede probar PIN sin parar.
        limiter.check("pin-device", Passwords.sha256(r.deviceToken()), 30, 300);
        return pins.login(r.deviceToken(), r.userId(), r.pin());
    }
}
