package com.isaacggr.goldforge.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static org.junit.jupiter.api.Assertions.*;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    @DisplayName("Deve retornar 404 limpo para NoResourceFoundException")
    void shouldReturn404ForNoResourceFound() {
        NoResourceFoundException ex = new NoResourceFoundException(HttpMethod.GET, "/rota-inexistente", "rota-inexistente");
        ResponseEntity<ErrorResponse> response = handler.handleNoResourceFound(ex);

        assertEquals(404, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertEquals("Recurso não encontrado", response.getBody().getMessage());
        assertNotNull(response.getBody().getTimestamp());
    }

    @Test
    @DisplayName("Deve retornar 405 para método HTTP não suportado")
    void shouldReturn405ForUnsupportedMethod() {
        HttpRequestMethodNotSupportedException ex = new HttpRequestMethodNotSupportedException("DELETE");
        ResponseEntity<ErrorResponse> response = handler.handleMethodNotSupported(ex);

        assertEquals(405, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertEquals(405, response.getBody().getStatus());
    }

    @Test
    @DisplayName("Deve retornar 415 para Content-Type não suportado")
    void shouldReturn415ForUnsupportedMediaType() {
        HttpMediaTypeNotSupportedException ex = new HttpMediaTypeNotSupportedException(MediaType.TEXT_PLAIN, java.util.List.of(MediaType.APPLICATION_JSON));
        ResponseEntity<ErrorResponse> response = handler.handleMediaTypeNotSupported(ex);

        assertEquals(415, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertEquals(415, response.getBody().getStatus());
    }

    @Test
    @DisplayName("Deve retornar 409 para falha de lock pessimista")
    void shouldReturn409ForPessimisticLockFailure() {
        PessimisticLockingFailureException ex = new PessimisticLockingFailureException("deadlock");
        ResponseEntity<ErrorResponse> response = handler.handleConcurrencyLock(ex);

        assertEquals(409, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertEquals(409, response.getBody().getStatus());
    }

    @Test
    @DisplayName("Deve sanitizar mensagens internas de IllegalArgumentException mantendo mensagens de domínio")
    void shouldSanitizeInternalIllegalArgumentMessages() {
        ResponseEntity<ErrorResponse> internal = handler.handleIllegalArgument(
                new IllegalArgumentException("java.lang.IllegalStateException: driver failure"));
        assertEquals(400, internal.getStatusCode().value());
        assertEquals("Parâmetro ou valor inválido informado na requisição", internal.getBody().getMessage());

        ResponseEntity<ErrorResponse> domain = handler.handleIllegalArgument(
                new IllegalArgumentException("Saldo insuficiente na meta para realizar o saque"));
        assertEquals(400, domain.getStatusCode().value());
        assertEquals("Saldo insuficiente na meta para realizar o saque", domain.getBody().getMessage());
    }
}
