package com.isaacggr.goldforge.controller;

import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.dto.library.LibraryClickResponseDTO;
import com.isaacggr.goldforge.dto.library.LibraryItemResponseDTO;
import com.isaacggr.goldforge.dto.library.LibraryProgressResponseDTO;
import com.isaacggr.goldforge.dto.library.LibraryProgressUpdateDTO;
import com.isaacggr.goldforge.service.LibraryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/library")
@RequiredArgsConstructor
@Tag(name = "Biblioteca da Forja", description = "Curadoria de livros e guias de educação financeira com acompanhamento de leitura")
@SecurityRequirement(name = "Bearer Authentication")
public class LibraryController {

    private final LibraryService libraryService;

    @Operation(summary = "Listar itens da Biblioteca da Forja", description = "Retorna o catálogo ativo de livros/guias curados com o progresso de leitura do usuário autenticado.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Catálogo retornado com sucesso",
                    content = @Content(array = @ArraySchema(schema = @Schema(implementation = LibraryItemResponseDTO.class)))),
            @ApiResponse(responseCode = "401", description = "Não autenticado")
    })
    @GetMapping
    public ResponseEntity<List<LibraryItemResponseDTO>> listCatalog(@AuthenticationPrincipal User user) {
        return ResponseEntity.ok(libraryService.listCatalog(user));
    }

    @Operation(summary = "Atualizar status de leitura", description = "Marca um item da biblioteca como 'Quero ler', 'Já li' ou remove a marcação (NONE).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Progresso atualizado com sucesso",
                    content = @Content(schema = @Schema(implementation = LibraryProgressResponseDTO.class))),
            @ApiResponse(responseCode = "400", description = "Status inválido"),
            @ApiResponse(responseCode = "401", description = "Não autenticado"),
            @ApiResponse(responseCode = "404", description = "Item não encontrado")
    })
    @PutMapping("/{itemId}/progress")
    public ResponseEntity<LibraryProgressResponseDTO> updateProgress(
            @AuthenticationPrincipal User user,
            @PathVariable UUID itemId,
            @Valid @RequestBody LibraryProgressUpdateDTO dto
    ) {
        return ResponseEntity.ok(libraryService.updateProgress(user, itemId, dto.status()));
    }

    @Operation(summary = "Registrar clique em link parceiro", description = "Incrementa a métrica anônima de cliques do item e retorna a URL de destino.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Clique registrado com sucesso",
                    content = @Content(schema = @Schema(implementation = LibraryClickResponseDTO.class))),
            @ApiResponse(responseCode = "401", description = "Não autenticado"),
            @ApiResponse(responseCode = "404", description = "Item não encontrado")
    })
    @PostMapping("/{itemId}/click")
    public ResponseEntity<LibraryClickResponseDTO> registerClick(
            @AuthenticationPrincipal User user,
            @PathVariable UUID itemId
    ) {
        return ResponseEntity.ok(libraryService.registerClick(itemId));
    }
}
