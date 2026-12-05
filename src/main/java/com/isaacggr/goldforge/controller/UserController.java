package com.isaacggr.goldforge.controller;

import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.dto.notification.NotificationPreferenceResponseDTO;
import com.isaacggr.goldforge.dto.notification.NotificationPreferenceUpdateDTO;
import com.isaacggr.goldforge.dto.user.AvatarUpdateDTO;
import com.isaacggr.goldforge.dto.user.UserCreateDTO;
import com.isaacggr.goldforge.dto.user.UserDataExportDTO;
import com.isaacggr.goldforge.dto.user.UserPasswordUpdateDTO;
import com.isaacggr.goldforge.dto.user.UserProfileUpdateDTO;
import com.isaacggr.goldforge.dto.user.UserResponseDTO;
import com.isaacggr.goldforge.exception.ErrorResponse;
import com.isaacggr.goldforge.service.AuthCookieService;
import com.isaacggr.goldforge.service.NotificationPreferenceService;
import com.isaacggr.goldforge.service.TokenService;
import com.isaacggr.goldforge.service.UserDataExportService;
import com.isaacggr.goldforge.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.Map;

@RestController
@RequestMapping("/users")
@Tag(name = "Usuários", description = "Endpoints para cadastro e gerenciamento de perfil de usuários")
public class UserController {

    private final UserService service;
    private final NotificationPreferenceService preferenceService;
    private final UserDataExportService userDataExportService;
    private final TokenService tokenService;
    private final AuthCookieService authCookieService;

    public UserController(
            UserService service,
            NotificationPreferenceService preferenceService,
            UserDataExportService userDataExportService,
            TokenService tokenService,
            AuthCookieService authCookieService
    ) {
        this.service = service;
        this.preferenceService = preferenceService;
        this.userDataExportService = userDataExportService;
        this.tokenService = tokenService;
        this.authCookieService = authCookieService;
    }

    // ✅ Criar usuário (Rota pública de cadastro)
    @PostMapping
    @Operation(summary = "Cadastrar usuário", description = "Cria um novo usuário na aplicação com senha criptografada via Argon2id. Rota pública.")
    @ApiResponse(responseCode = "201", description = "Usuário criado com sucesso")
    @ApiResponse(responseCode = "409", description = "E-mail já cadastrado ou em período de retenção de 30 dias",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    public ResponseEntity<UserResponseDTO> create(
            @RequestBody @Valid UserCreateDTO dto
    ) {
        UserResponseDTO response = service.create(dto);
        URI location = ServletUriComponentsBuilder
                .fromCurrentContextPath()
                .path("/users/me")
                .build()
                .toUri();
        return ResponseEntity.created(location).body(response);
    }

    // ✅ Obter perfil do usuário autenticado (Zero IDOR)
    @GetMapping("/me")
    @Operation(summary = "Obter perfil autenticado", description = "Retorna os dados cadastrais do próprio usuário autenticado. Essencial para o carregamento de sessão no front-end.")
    @ApiResponse(responseCode = "200", description = "Perfil retornado com sucesso")
    @ApiResponse(responseCode = "404", description = "Usuário não encontrado",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    public ResponseEntity<UserResponseDTO> getProfile(
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(service.findById(user.getId()));
    }

    // ✅ Exportar dados do usuário autenticado (LGPD - Direito à Portabilidade)
    @GetMapping("/me/export")
    @Operation(summary = "Exportar dados da conta (LGPD)", description = "Retorna um pacote JSON com perfil, transações, orçamentos, metas, contas e parcelamentos do usuário autenticado")
    @ApiResponse(responseCode = "200", description = "Exportação gerada com sucesso")
    public ResponseEntity<UserDataExportDTO> exportMyData(
            @AuthenticationPrincipal User user
    ) {
        UserDataExportDTO payload = userDataExportService.exportUserData(user.getId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"goldforge-export.json\"")
                .body(payload);
    }

    // ✅ Atualizar nome do perfil autenticado (Zero IDOR)
    @PatchMapping("/me")
    @Operation(summary = "Atualizar perfil autenticado", description = "Atualiza os dados editáveis do perfil (nome) do usuário autenticado sem necessidade de verificação por e-mail")
    @ApiResponse(responseCode = "200", description = "Perfil atualizado com sucesso")
    @ApiResponse(responseCode = "404", description = "Usuário não encontrado",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    public ResponseEntity<UserResponseDTO> updateProfile(
            @RequestBody @Valid UserProfileUpdateDTO dto,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(service.updateProfile(user.getId(), dto));
    }

    // ✅ Atualizar avatar RPG do usuário autenticado (Zero IDOR)
    @PatchMapping("/me/avatar")
    @Operation(summary = "Atualizar avatar RPG", description = "Altera o avatar RPG ativo do jogador. Zero IDOR.")
    @ApiResponse(responseCode = "200", description = "Avatar atualizado com sucesso")
    @ApiResponse(responseCode = "404", description = "Usuário não encontrado",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    public ResponseEntity<UserResponseDTO> updateAvatar(
            @RequestBody @Valid AvatarUpdateDTO dto,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(service.updateAvatar(user.getId(), dto.avatarId()));
    }

    // ✅ Alterar senha do usuário autenticado (revoga tokens antigos em outros dispositivos e renova cookie atual)
    @PatchMapping("/me/password")
    @Operation(summary = "Alterar senha do perfil autenticado", description = "Altera a senha da conta autenticada validando a senha atual, revogando sessões anteriores e renovando o cookie da sessão atual")
    @ApiResponse(responseCode = "200", description = "Senha alterada com sucesso")
    @ApiResponse(responseCode = "404", description = "Usuário não encontrado",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    public ResponseEntity<Map<String, String>> changePassword(
            @RequestBody @Valid UserPasswordUpdateDTO dto,
            @AuthenticationPrincipal User user
    ) {
        User updatedUser = service.changePassword(user.getId(), dto);
        String refreshedToken = tokenService.generateToken(updatedUser);
        ResponseCookie refreshedCookie = authCookieService.createAuthCookie(
                refreshedToken,
                tokenService.getExpirationMillis()
        );
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshedCookie.toString())
                .body(Map.of("message", "Senha alterada com sucesso."));
    }

    @GetMapping("/me/notification-preferences")
    @Operation(
            summary = "Obter preferências de notificação",
            description = "Retorna as preferências de alertas por e-mail e notificações no aplicativo do usuário autenticado"
    )
    @ApiResponse(responseCode = "200", description = "Preferências retornadas com sucesso")
    @ApiResponse(responseCode = "404", description = "Usuário não encontrado",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    public ResponseEntity<NotificationPreferenceResponseDTO> getNotificationPreferences(
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(preferenceService.getPreferences(user.getId()));
    }

    @PutMapping("/me/notification-preferences")
    @Operation(
            summary = "Atualizar preferências de notificação",
            description = "Atualiza as preferências de alertas de contas, relatórios mensais, orçamentos e metas do usuário autenticado"
    )
    @ApiResponse(responseCode = "200", description = "Preferências atualizadas com sucesso")
    @ApiResponse(responseCode = "404", description = "Usuário não encontrado",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    public ResponseEntity<NotificationPreferenceResponseDTO> updateNotificationPreferences(
            @RequestBody @Valid NotificationPreferenceUpdateDTO dto,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(preferenceService.updatePreferences(user.getId(), dto));
    }

    // ✅ Excluir própria conta (Zero IDOR + limpa cookie de sessão)
    @DeleteMapping("/me")
    @Operation(summary = "Excluir própria conta", description = "Realiza a exclusão lógica (soft delete) da conta do próprio usuário autenticado com período de retenção de 30 dias")
    @ApiResponse(responseCode = "204", description = "Conta desativada com sucesso")
    @ApiResponse(responseCode = "404", description = "Usuário não encontrado",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "409", description = "Usuário já se encontra desativado",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal User user
    ) {
        service.delete(user.getId());
        ResponseCookie logoutCookie = authCookieService.createLogoutCookie();
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, logoutCookie.toString())
                .build();
    }
}
