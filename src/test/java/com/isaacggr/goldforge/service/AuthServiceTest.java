package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.entity.VerificationToken;
import com.isaacggr.goldforge.domain.enums.TokenType;
import com.isaacggr.goldforge.dto.auth.AuthenticatedSession;
import com.isaacggr.goldforge.dto.auth.ForgotPasswordRequestDTO;
import com.isaacggr.goldforge.dto.auth.GoogleLoginRequestDTO;
import com.isaacggr.goldforge.dto.auth.LoginRequestDTO;
import com.isaacggr.goldforge.dto.auth.ResetPasswordRequestDTO;
import com.isaacggr.goldforge.dto.auth.VerifyEmailRequestDTO;
import com.isaacggr.goldforge.exception.BusinessException;
import com.isaacggr.goldforge.exception.ForbiddenException;
import com.isaacggr.goldforge.exception.UnauthorizedException;
import com.isaacggr.goldforge.repository.UserNotificationPreferenceRepository;
import com.isaacggr.goldforge.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private UserNotificationPreferenceRepository preferenceRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private TokenService tokenService;

    @Mock
    private VerificationTokenService verificationTokenService;

    @Mock
    private EmailService emailService;

    @Mock
    private GoogleTokenVerifierService googleTokenVerifierService;

    private AuthService authService;
    private final long expiration = 86400000;
    private User sampleUser;

    @BeforeEach
    void setUp() {
        authService = new AuthService(
                userRepository,
                preferenceRepository,
                passwordEncoder,
                tokenService,
                verificationTokenService,
                emailService,
                googleTokenVerifierService,
                expiration
        );
        sampleUser = new User("Isaac Gregorio", "isaac@example.com", "encodedPassword123");
        sampleUser.verifyEmail();
        ReflectionTestUtils.setField(sampleUser, "id", UUID.randomUUID());
    }

    @Test
    @DisplayName("Deve realizar login com sucesso e retornar sessão com token JWT e metadados Cookie")
    void login_Success() {
        LoginRequestDTO dto = new LoginRequestDTO("isaac@example.com", "plainPassword123");

        when(userRepository.findByEmail(dto.email())).thenReturn(Optional.of(sampleUser));
        when(passwordEncoder.matches(dto.password(), sampleUser.getPasswordHash())).thenReturn(true);
        when(tokenService.generateToken(sampleUser)).thenReturn("fake.jwt.token");

        AuthenticatedSession session = authService.login(dto);

        assertNotNull(session);
        assertEquals("fake.jwt.token", session.token());
        assertEquals("Cookie", session.response().type());
        assertEquals(expiration, session.response().expiresIn());
        assertNull(session.response().reactivated());
        verify(tokenService).generateToken(sampleUser);
    }

    @Test
    @DisplayName("Deve executar Lazy Rehashing e atualizar a senha para Argon2id quando upgradeEncoding for true")
    void login_Success_ShouldExecuteLazyRehashing_WhenUpgradeEncodingIsTrue() {
        LoginRequestDTO dto = new LoginRequestDTO("isaac@example.com", "plainPassword123");
        String newArgon2Hash = "$argon2id$v=19$m=16384,t=2,p=1$fakeSalt$fakeArgon2Hash";

        when(userRepository.findByEmail(dto.email())).thenReturn(Optional.of(sampleUser));
        when(passwordEncoder.matches(dto.password(), sampleUser.getPasswordHash())).thenReturn(true);
        when(passwordEncoder.upgradeEncoding(sampleUser.getPasswordHash())).thenReturn(true);
        when(passwordEncoder.encode(dto.password())).thenReturn(newArgon2Hash);
        when(tokenService.generateToken(sampleUser)).thenReturn("fake.jwt.token");

        AuthenticatedSession session = authService.login(dto);

        assertNotNull(session);
        assertEquals("fake.jwt.token", session.token());
        assertEquals(newArgon2Hash, sampleUser.getPasswordHash(), "A entidade User deve ter sua senha atualizada para o novo hash");
        verify(passwordEncoder).encode("plainPassword123");
        verify(userRepository).save(sampleUser);
    }

    @Test
    @DisplayName("Não deve persistir atualização de senha quando upgradeEncoding for false")
    void login_Success_ShouldNotRehash_WhenUpgradeEncodingIsFalse() {
        LoginRequestDTO dto = new LoginRequestDTO("isaac@example.com", "plainPassword123");

        when(userRepository.findByEmail(dto.email())).thenReturn(Optional.of(sampleUser));
        when(passwordEncoder.matches(dto.password(), sampleUser.getPasswordHash())).thenReturn(true);
        when(passwordEncoder.upgradeEncoding(sampleUser.getPasswordHash())).thenReturn(false);
        when(tokenService.generateToken(sampleUser)).thenReturn("fake.jwt.token");

        AuthenticatedSession session = authService.login(dto);

        assertNotNull(session);
        verify(passwordEncoder, never()).encode(any());
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("Deve lançar ForbiddenException (403) quando o e-mail não tiver sido verificado")
    void login_ThrowsForbidden_WhenEmailNotVerified() {
        User unverifiedUser = new User("Pendente", "pendente@example.com", "encodedPassword123");
        ReflectionTestUtils.setField(unverifiedUser, "id", UUID.randomUUID());
        LoginRequestDTO dto = new LoginRequestDTO("pendente@example.com", "plainPassword123");

        when(userRepository.findByEmail(dto.email())).thenReturn(Optional.of(unverifiedUser));
        when(passwordEncoder.matches(dto.password(), unverifiedUser.getPasswordHash())).thenReturn(true);

        ForbiddenException exception = assertThrows(
                ForbiddenException.class,
                () -> authService.login(dto)
        );

        assertEquals("Por favor, confirme seu e-mail antes de efetuar login.", exception.getMessage());
        verify(tokenService, never()).generateToken(any());
    }

    @Test
    @DisplayName("Deve confirmar o e-mail com sucesso e ativar a conta")
    void verifyEmail_Success() {
        User pendingUser = new User("Ativacao", "ativacao@example.com", "encodedPassword123");
        UUID pendingUserId = UUID.randomUUID();
        ReflectionTestUtils.setField(pendingUser, "id", pendingUserId);
        assertFalse(pendingUser.isEmailVerified());

        VerifyEmailRequestDTO dto = new VerifyEmailRequestDTO("ativacao@example.com", "123456");

        when(verificationTokenService.validateTokenWithEmailForUserId("ativacao@example.com", "123456", TokenType.EMAIL_VERIFICATION))
                .thenReturn(pendingUserId);
        when(userRepository.findById(pendingUserId)).thenReturn(Optional.of(pendingUser));

        authService.verifyEmail(dto);

        assertTrue(pendingUser.isEmailVerified());
        verify(userRepository, times(1)).save(pendingUser);
    }

    @Test
    @DisplayName("Deve lançar UnauthorizedException para usuário inexistente (mitigando timing oracle) ou senha incorreta")
    void login_ThrowsUnauthorized_WhenCredentialsInvalid() {
        LoginRequestDTO unknownUser = new LoginRequestDTO("notfound@example.com", "password");
        when(userRepository.findByEmail(unknownUser.email())).thenReturn(Optional.empty());

        UnauthorizedException notFoundEx = assertThrows(UnauthorizedException.class, () -> authService.login(unknownUser));
        assertEquals("Credenciais inválidas", notFoundEx.getMessage());
        verify(passwordEncoder).matches(eq("password"), contains("$argon2id$"));

        LoginRequestDTO wrongPass = new LoginRequestDTO("isaac@example.com", "wrongPassword");
        when(userRepository.findByEmail(wrongPass.email())).thenReturn(Optional.of(sampleUser));
        when(passwordEncoder.matches(wrongPass.password(), sampleUser.getPasswordHash())).thenReturn(false);

        UnauthorizedException wrongPassEx = assertThrows(UnauthorizedException.class, () -> authService.login(wrongPass));
        assertEquals("Credenciais inválidas", wrongPassEx.getMessage());

        verify(tokenService, never()).generateToken(any());
    }

    @Test
    @DisplayName("Deve reativar automaticamente a conta quando usuário excluído logar dentro de 30 dias com senha válida")
    void login_ReactivatesDeletedUser_WhenWithin30DaysAndValidPassword() {
        LoginRequestDTO dto = new LoginRequestDTO("isaac@example.com", "plainPassword123");
        sampleUser.markAsDeleted();

        when(userRepository.findByEmail(dto.email())).thenReturn(Optional.of(sampleUser));
        when(passwordEncoder.matches(dto.password(), sampleUser.getPasswordHash())).thenReturn(true);
        when(tokenService.generateToken(sampleUser)).thenReturn("reactivated.jwt.token");

        AuthenticatedSession session = authService.login(dto);

        assertFalse(sampleUser.isDeleted());
        assertNull(sampleUser.getDeletedAt());
        assertTrue(Boolean.TRUE.equals(session.response().reactivated()));
        assertEquals("reactivated.jwt.token", session.token());
        verify(userRepository).save(sampleUser);
        verify(tokenService).generateToken(sampleUser);
    }

    @Test
    @DisplayName("Deve lançar UnauthorizedException e manter conta excluída quando senha falhar ou carência de 30 dias expirar")
    void login_ThrowsUnauthorizedAndKeepsDeleted_WhenReactivationDisallowed() {
        sampleUser.markAsDeleted();
        LoginRequestDTO wrongPassword = new LoginRequestDTO("isaac@example.com", "wrongPassword");
        when(userRepository.findByEmail("isaac@example.com")).thenReturn(Optional.of(sampleUser));
        when(passwordEncoder.matches("wrongPassword", sampleUser.getPasswordHash())).thenReturn(false);

        UnauthorizedException wrongEx = assertThrows(UnauthorizedException.class, () -> authService.login(wrongPassword));
        assertEquals("Credenciais inválidas", wrongEx.getMessage());
        assertTrue(sampleUser.isDeleted());
        assertNotNull(sampleUser.getDeletedAt());

        ReflectionTestUtils.setField(sampleUser, "deletedAt", AppTime.now().minusDays(31));
        LoginRequestDTO expiredWindow = new LoginRequestDTO("isaac@example.com", "plainPassword123");
        when(passwordEncoder.matches("plainPassword123", sampleUser.getPasswordHash())).thenReturn(true);

        UnauthorizedException expiredEx = assertThrows(UnauthorizedException.class, () -> authService.login(expiredWindow));
        assertEquals("Credenciais inválidas", expiredEx.getMessage());
        assertTrue(sampleUser.isDeleted());

        verify(userRepository, never()).save(any());
        verify(tokenService, never()).generateToken(any());
    }

    @Test
    @DisplayName("Deve gerar código e enviar e-mail de recuperação quando o e-mail existir")
    void forgotPassword_Success_WhenUserExists() {
        ForgotPasswordRequestDTO dto = new ForgotPasswordRequestDTO("isaac@example.com");
        VerificationToken token = new VerificationToken(sampleUser, "654321", TokenType.PASSWORD_RESET, AppTime.now().plusMinutes(30));

        when(userRepository.findByEmail(dto.email())).thenReturn(Optional.of(sampleUser));
        when(verificationTokenService.createPasswordResetToken(sampleUser)).thenReturn(token);

        authService.forgotPassword(dto);

        verify(verificationTokenService).createPasswordResetToken(sampleUser);
        verify(emailService).sendPasswordResetEmail(eq("isaac@example.com"), eq("Isaac Gregorio"), eq("654321"));
    }

    @Test
    @DisplayName("Deve silenciar e não vazar erro quando o e-mail não existir na recuperação (Anti-Enumeração OWASP)")
    void forgotPassword_SilentSuccess_WhenUserNotFound() {
        ForgotPasswordRequestDTO dto = new ForgotPasswordRequestDTO("desconhecido@example.com");

        when(userRepository.findByEmail(dto.email())).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> authService.forgotPassword(dto));

        verify(verificationTokenService, never()).createPasswordResetToken(any());
        verify(emailService, never()).sendPasswordResetEmail(any(), any(), any());
    }

    @Test
    @DisplayName("Deve redefinir senha com sucesso quando código e e-mail forem válidos")
    void resetPassword_Success() {
        ResetPasswordRequestDTO dto = new ResetPasswordRequestDTO("isaac@example.com", "654321", "NovaSenhaForte123!");

        when(verificationTokenService.validateTokenWithEmailForUserId("isaac@example.com", "654321", TokenType.PASSWORD_RESET))
                .thenReturn(sampleUser.getId());
        when(userRepository.findById(sampleUser.getId())).thenReturn(Optional.of(sampleUser));
        when(passwordEncoder.encode("NovaSenhaForte123!")).thenReturn("newBcryptHash123");

        authService.resetPassword(dto);

        assertEquals("newBcryptHash123", sampleUser.getPasswordHash());
        verify(userRepository).save(sampleUser);
    }

    @Test
    @DisplayName("Deve lançar BusinessException quando o código for inválido ou bloqueado por tentativas")
    void resetPassword_ThrowsBusinessException_WhenTokenInvalidOrLocked() {
        ResetPasswordRequestDTO dto = new ResetPasswordRequestDTO("isaac@example.com", "000000", "NovaSenhaForte123!");

        when(verificationTokenService.validateTokenWithEmailForUserId("isaac@example.com", "000000", TokenType.PASSWORD_RESET))
                .thenThrow(new BusinessException("Código incorreto. Tentativas restantes: 4"));

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> authService.resetPassword(dto)
        );

        assertEquals("Código incorreto. Tentativas restantes: 4", exception.getMessage());
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("Deve autenticar com sucesso conta existente via Google Login e ativar e-mail pendente")
    void loginWithGoogle_ExistingUser_Success() {
        GoogleLoginRequestDTO dto = new GoogleLoginRequestDTO("valid.google.id.token");
        GoogleTokenVerifierService.GoogleUserData googleData =
                new GoogleTokenVerifierService.GoogleUserData("isaac@example.com", "Isaac Google", true);

        when(googleTokenVerifierService.verifyCredentials(dto)).thenReturn(googleData);
        when(userRepository.findByEmail("isaac@example.com")).thenReturn(Optional.of(sampleUser));
        when(tokenService.generateToken(sampleUser)).thenReturn("jwt.google.existing");

        AuthenticatedSession session = authService.loginWithGoogle(dto);

        assertNotNull(session);
        assertEquals("jwt.google.existing", session.token());
        assertEquals("Cookie", session.response().type());
        assertTrue(sampleUser.isEmailVerified());
        verify(userRepository).save(sampleUser);
    }

    @Test
    @DisplayName("Deve cadastrar automaticamente novo usuário com e-mail verificado via Google Login")
    void loginWithGoogle_NewUser_CreatesAndAuthenticates() {
        GoogleLoginRequestDTO dto = new GoogleLoginRequestDTO("valid.google.id.token.new");
        GoogleTokenVerifierService.GoogleUserData googleData =
                new GoogleTokenVerifierService.GoogleUserData("novo.google@example.com", "Novo Aventureiro", true);

        when(googleTokenVerifierService.verifyCredentials(dto)).thenReturn(googleData);
        when(userRepository.findByEmail("novo.google@example.com")).thenReturn(Optional.empty());
        when(passwordEncoder.encode(anyString())).thenReturn("$argon2id$randomHash");
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
            return u;
        });
        when(tokenService.generateToken(any(User.class))).thenReturn("jwt.google.new");

        AuthenticatedSession session = authService.loginWithGoogle(dto);

        assertNotNull(session);
        assertEquals("jwt.google.new", session.token());
        assertEquals("Cookie", session.response().type());
        verify(preferenceRepository).save(any());
        verify(userRepository).save(any(User.class));
    }

    @Test
    @DisplayName("Deve reativar conta excluída dentro de 30 dias via Google Login")
    void loginWithGoogle_ReactivatesDeletedUser() {
        GoogleLoginRequestDTO dto = new GoogleLoginRequestDTO("valid.google.id.token.reactivate");
        GoogleTokenVerifierService.GoogleUserData googleData =
                new GoogleTokenVerifierService.GoogleUserData("isaac@example.com", "Isaac Gregorio", true);

        sampleUser.markAsDeleted();
        when(googleTokenVerifierService.verifyCredentials(dto)).thenReturn(googleData);
        when(userRepository.findByEmail("isaac@example.com")).thenReturn(Optional.of(sampleUser));
        when(tokenService.generateToken(sampleUser)).thenReturn("jwt.google.reactivated");

        AuthenticatedSession session = authService.loginWithGoogle(dto);

        assertNotNull(session);
        assertFalse(sampleUser.isDeleted());
        assertTrue(Boolean.TRUE.equals(session.response().reactivated()));
        verify(userRepository).save(sampleUser);
    }

    @Test
    @DisplayName("Deve autenticar com sucesso usando accessToken do fluxo OAuth do Google")
    void loginWithGoogle_AccessToken_Success() {
        GoogleLoginRequestDTO dto = new GoogleLoginRequestDTO(null, "ya29.valid.access.token");
        GoogleTokenVerifierService.GoogleUserData googleData =
                new GoogleTokenVerifierService.GoogleUserData("isaac@example.com", "Isaac Google", true);

        when(googleTokenVerifierService.verifyCredentials(dto)).thenReturn(googleData);
        when(userRepository.findByEmail("isaac@example.com")).thenReturn(Optional.of(sampleUser));
        when(tokenService.generateToken(sampleUser)).thenReturn("jwt.google.access");

        AuthenticatedSession session = authService.loginWithGoogle(dto);

        assertNotNull(session);
        assertEquals("jwt.google.access", session.token());
        assertEquals("Cookie", session.response().type());
    }

    @Test
    @DisplayName("Deve rotacionar senha e invalidar tokens pendentes ao ativar conta local não verificada via Google (anti pre-hijacking)")
    void loginWithGoogle_UnverifiedLocalAccount_RotatesPasswordAndInvalidatesTokens() {
        User unverifiedUser = new User("Vítima", "vitima@example.com", "attackerKnownPasswordHash");
        UUID unverifiedId = UUID.randomUUID();
        ReflectionTestUtils.setField(unverifiedUser, "id", unverifiedId);
        assertFalse(unverifiedUser.isEmailVerified());

        GoogleLoginRequestDTO dto = new GoogleLoginRequestDTO("valid.google.id.token");
        GoogleTokenVerifierService.GoogleUserData googleData =
                new GoogleTokenVerifierService.GoogleUserData("vitima@example.com", "Vítima Google", true);

        when(googleTokenVerifierService.verifyCredentials(dto)).thenReturn(googleData);
        when(userRepository.findByEmail("vitima@example.com")).thenReturn(Optional.of(unverifiedUser));
        when(passwordEncoder.encode(anyString())).thenReturn("$argon2id$rotatedSecretHash");
        when(tokenService.generateToken(unverifiedUser)).thenReturn("jwt.google.secure");

        AuthenticatedSession session = authService.loginWithGoogle(dto);

        assertNotNull(session);
        assertTrue(unverifiedUser.isEmailVerified());
        assertEquals("$argon2id$rotatedSecretHash", unverifiedUser.getPasswordHash());
        assertNotEquals("attackerKnownPasswordHash", unverifiedUser.getPasswordHash());
        verify(verificationTokenService).invalidateAllPendingTokens(unverifiedId);
        verify(userRepository).save(unverifiedUser);
    }
}

