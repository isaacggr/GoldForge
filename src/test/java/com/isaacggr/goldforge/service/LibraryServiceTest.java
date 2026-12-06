package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.domain.entity.LibraryItem;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.entity.UserGameProfile;
import com.isaacggr.goldforge.domain.entity.UserLibraryProgress;
import com.isaacggr.goldforge.domain.enums.LibraryItemType;
import com.isaacggr.goldforge.domain.enums.LibraryProgressStatus;
import com.isaacggr.goldforge.domain.enums.LibraryTrack;
import com.isaacggr.goldforge.dto.library.LibraryClickResponseDTO;
import com.isaacggr.goldforge.dto.library.LibraryItemResponseDTO;
import com.isaacggr.goldforge.dto.library.LibraryProgressResponseDTO;
import com.isaacggr.goldforge.exception.NotFoundException;
import com.isaacggr.goldforge.repository.LibraryItemRepository;
import com.isaacggr.goldforge.repository.UserGameProfileRepository;
import com.isaacggr.goldforge.repository.UserLibraryProgressRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LibraryServiceTest {

    @Mock
    private LibraryItemRepository libraryItemRepository;

    @Mock
    private UserLibraryProgressRepository progressRepository;

    @Mock
    private UserGameProfileRepository gameProfileRepository;

    private LibraryService libraryService;
    private User user;
    private LibraryItem bookLevel1;
    private LibraryItem bookLevel4;

    @BeforeEach
    void setUp() {
        libraryService = new LibraryService(
                libraryItemRepository,
                progressRepository,
                gameProfileRepository,
                "goldforge-20"
        );

        user = new User("Aventureiro", "user@goldforge.com", "encoded");
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());

        bookLevel1 = new LibraryItem(
                "pai-rico",
                "Pai Rico, Pai Pobre",
                "Robert Kiyosaki",
                LibraryTrack.PRIMEIROS_PASSOS,
                LibraryItemType.BOOK,
                1,
                "Resumo prático",
                "Ponto 1|Ponto 2|Ponto 3",
                "https://www.amazon.com.br/s?k=Pai+Rico&i=stripbooks",
                "Clássico",
                "amber",
                1
        );
        ReflectionTestUtils.setField(bookLevel1, "id", UUID.randomUUID());

        bookLevel4 = new LibraryItem(
                "do-mil-ao-milhao",
                "Do Mil ao Milhão",
                "Thiago Nigro",
                LibraryTrack.INVESTIMENTOS,
                LibraryItemType.BOOK,
                4,
                "Resumo investimentos",
                "Pilar 1|Pilar 2",
                "https://www.amazon.com.br/dp/8595083274",
                "Brasileiro",
                "emerald",
                2
        );
        ReflectionTestUtils.setField(bookLevel4, "id", UUID.randomUUID());
    }

    @Test
    @DisplayName("Deve listar catálogo mesclando progresso do usuário, nível recomendado e tag Amazon")
    void shouldListCatalogWithUserProgressAndAffiliateTag() {
        UserGameProfile profile = new UserGameProfile(user);
        ReflectionTestUtils.setField(profile, "currentLevel", 2);

        UserLibraryProgress progress = new UserLibraryProgress(user, bookLevel1, LibraryProgressStatus.COMPLETED);

        when(gameProfileRepository.findByUserId(user.getId())).thenReturn(Optional.of(profile));
        when(progressRepository.findByUserId(user.getId())).thenReturn(List.of(progress));
        when(libraryItemRepository.findByActiveTrueOrderByDisplayOrderAscTitleAsc())
                .thenReturn(List.of(bookLevel1, bookLevel4));

        List<LibraryItemResponseDTO> result = libraryService.listCatalog(user);

        assertEquals(2, result.size());

        LibraryItemResponseDTO first = result.get(0);
        assertEquals(LibraryProgressStatus.COMPLETED, first.userStatus());
        assertTrue(first.recommendedForCurrentLevel());
        assertEquals(List.of("Ponto 1", "Ponto 2", "Ponto 3"), first.keyTakeaways());
        assertEquals("https://www.amazon.com.br/s?k=Pai+Rico&i=stripbooks&tag=goldforge-20", first.affiliateUrl());

        LibraryItemResponseDTO second = result.get(1);
        assertEquals(LibraryProgressStatus.NONE, second.userStatus());
        assertFalse(second.recommendedForCurrentLevel());
        assertEquals("https://www.amazon.com.br/dp/8595083274?tag=goldforge-20", second.affiliateUrl());
    }

    @Test
    @DisplayName("Não deve duplicar parâmetro tag ou modificar links não-Amazon")
    void shouldNotDuplicateTagOrModifyNonAmazonLinks() {
        assertEquals(
                "https://www.amazon.com.br/dp/123?tag=custom-20",
                libraryService.buildAffiliateUrl("https://www.amazon.com.br/dp/123?tag=custom-20")
        );
        assertEquals(
                "https://hotmart.com/produto/curso-financas",
                libraryService.buildAffiliateUrl("https://hotmart.com/produto/curso-financas")
        );
    }

    @Test
    @DisplayName("Deve criar, atualizar e remover progresso de leitura do usuário")
    void shouldUpdateAndClearProgress() {
        when(libraryItemRepository.findByIdAndActiveTrue(bookLevel1.getId()))
                .thenReturn(Optional.of(bookLevel1));
        when(progressRepository.findByUserIdAndLibraryItemId(user.getId(), bookLevel1.getId()))
                .thenReturn(Optional.empty());
        when(progressRepository.save(any(UserLibraryProgress.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        LibraryProgressResponseDTO created = libraryService.updateProgress(
                user, bookLevel1.getId(), LibraryProgressStatus.WANT_TO_READ
        );

        assertEquals(LibraryProgressStatus.WANT_TO_READ, created.status());
        verify(progressRepository).save(any(UserLibraryProgress.class));

        UserLibraryProgress existing = new UserLibraryProgress(user, bookLevel1, LibraryProgressStatus.WANT_TO_READ);
        when(progressRepository.findByUserIdAndLibraryItemId(user.getId(), bookLevel1.getId()))
                .thenReturn(Optional.of(existing));

        LibraryProgressResponseDTO cleared = libraryService.updateProgress(
                user, bookLevel1.getId(), LibraryProgressStatus.NONE
        );

        assertEquals(LibraryProgressStatus.NONE, cleared.status());
        verify(progressRepository).delete(existing);
    }

    @Test
    @DisplayName("Deve incrementar contador de cliques e retornar URL parceira")
    void shouldRegisterClickAndReturnUrl() {
        when(libraryItemRepository.findByIdAndActiveTrue(bookLevel4.getId()))
                .thenReturn(Optional.of(bookLevel4));
        when(libraryItemRepository.incrementClickCount(eq(bookLevel4.getId()), any()))
                .thenReturn(1);

        LibraryClickResponseDTO response = libraryService.registerClick(bookLevel4.getId());

        assertEquals(bookLevel4.getId(), response.itemId());
        assertEquals("https://www.amazon.com.br/dp/8595083274?tag=goldforge-20", response.redirectUrl());
        verify(libraryItemRepository).incrementClickCount(eq(bookLevel4.getId()), any());
    }

    @Test
    @DisplayName("Deve lançar NotFoundException ao registrar clique ou progresso em item inexistente")
    void shouldThrowNotFoundForMissingItem() {
        UUID unknownId = UUID.randomUUID();
        when(libraryItemRepository.findByIdAndActiveTrue(unknownId)).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> libraryService.registerClick(unknownId));
        assertThrows(NotFoundException.class, () -> libraryService.updateProgress(user, unknownId, LibraryProgressStatus.COMPLETED));
    }
}
