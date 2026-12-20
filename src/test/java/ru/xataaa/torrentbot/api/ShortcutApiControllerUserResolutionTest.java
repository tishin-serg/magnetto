package ru.xataaa.torrentbot.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.scheduler.Schedulers;
import ru.xataaa.torrentbot.application.ApiIdempotencyRepository;
import ru.xataaa.torrentbot.application.DeliveryTarget;
import ru.xataaa.torrentbot.application.DownloadApplicationService;
import ru.xataaa.torrentbot.application.DownloadControlService;
import ru.xataaa.torrentbot.application.DownloadQueryService;
import ru.xataaa.torrentbot.application.ShortcutPreferences;
import ru.xataaa.torrentbot.application.ShortcutPreferencesRepository;
import ru.xataaa.torrentbot.config.ShortcutApiProperties;
import ru.xataaa.torrentbot.downloadlink.DownloadLinkService;
import ru.xataaa.torrentbot.downloadlink.HomeDownloadLinkService;
import ru.xataaa.torrentbot.file.DownloadFileRepository;
import ru.xataaa.torrentbot.job.DownloadJobRepository;
import ru.xataaa.torrentbot.media.HomeMediaLibraryFile;
import ru.xataaa.torrentbot.media.HomeWebdavMediaLibraryService;
import ru.xataaa.torrentbot.media.S3MediaLibraryFile;
import ru.xataaa.torrentbot.media.S3MediaLibraryService;

class ShortcutApiControllerUserResolutionTest {

    @Test
    void createsDownloadForUserResolvedFromTelegramMigration() throws Exception {
        UUID configuredUserId = UUID.randomUUID();
        UUID migratedUserId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        long telegramChatId = 42L;
        DownloadApplicationService application = mock(DownloadApplicationService.class);
        ShortcutPreferencesRepository preferences = mock(ShortcutPreferencesRepository.class);
        ApiIdempotencyRepository idempotency = mock(ApiIdempotencyRepository.class);
        ShortcutApiProperties properties = new ShortcutApiProperties(true, configuredUserId, telegramChatId,
                sha256("test-token"), null, 30, 5, "https://example.test", 24, "temporary/");
        ShortcutApiController controller = new ShortcutApiController(properties, application,
                mock(DownloadQueryService.class), mock(DownloadControlService.class), preferences, idempotency);
        ShortcutPreferences profile = ShortcutPreferences.defaults();
        when(preferences.ensureUser(configuredUserId, telegramChatId)).thenReturn(migratedUserId);
        when(idempotency.find(migratedUserId, "request-1")).thenReturn(Optional.empty());
        when(preferences.find(migratedUserId)).thenReturn(profile);
        when(application.create(eq(migratedUserId), eq(telegramChatId), eq("movie-selection"), eq(null),
                eq(null), eq(Set.of()), eq(null), eq(null), eq(DeliveryTarget.HOME_LIBRARY), eq(true), eq(profile)))
                .thenAnswer(invocation -> {
                    assertFalse(Schedulers.isInNonBlockingThread());
                    return jobId;
                });
        when(idempotency.saveIfAbsent(migratedUserId, "request-1", jobId)).thenReturn(true);

        ResponseEntity<?> response = controller.create("Bearer test-token", "request-1",
                new ShortcutApiController.CreateRequest("movie-selection", null, null, Set.of(), null, null,
                        DeliveryTarget.HOME_LIBRARY, true)).block();

        assertEquals(202, response.getStatusCode().value());
        verify(application).create(eq(migratedUserId), eq(telegramChatId), eq("movie-selection"), eq(null),
                eq(null), eq(Set.of()), eq(null), eq(null), eq(DeliveryTarget.HOME_LIBRARY), eq(true), eq(profile));
    }

    @Test
    void protectsLibrarySearchAndReturnsLinksOnlyForKnownFiles() throws Exception {
        ShortcutApiProperties properties = new ShortcutApiProperties(true, UUID.randomUUID(), 42L,
                sha256("test-token"), sha256("mcp-token"), 30, 5, "https://example.test", 24, "temporary/");
        var home = mock(HomeWebdavMediaLibraryService.class);
        var homeLinks = mock(HomeDownloadLinkService.class);
        var s3 = mock(S3MediaLibraryService.class);
        var homeFile = new HomeMediaLibraryFile("Фильм.mkv", "Каталог/Фильм.mkv", 100, null,
                "http://100.64.0.1:8085/catalog/movie.mkv", "http://192.168.0.1:8085/catalog/movie.mkv");
        var s3File = new S3MediaLibraryFile("Фильм.mkv", "media-library/movie.mkv", 100, null);
        when(home.listFiles()).thenReturn(List.of(homeFile));
        when(homeLinks.fileKey(homeFile)).thenReturn("HomeMediaFileId1");
        when(homeLinks.findFileByKey("HomeMediaFileId1")).thenReturn(Optional.of(homeFile));
        when(s3.findFileByKey("s3id")).thenReturn(s3File);
        when(s3.createPresignedUrl(s3File.objectKey())).thenReturn("https://example.test/signed");
        DownloadQueryService query = new DownloadQueryService(mock(DownloadJobRepository.class),
                mock(DownloadFileRepository.class), mock(DownloadLinkService.class), s3, properties, home, homeLinks);
        ShortcutApiController controller = new ShortcutApiController(properties, mock(DownloadApplicationService.class),
                query, mock(DownloadControlService.class), mock(ShortcutPreferencesRepository.class), mock(ApiIdempotencyRepository.class));
        WebTestClient client = WebTestClient.bindToController(controller)
                .controllerAdvice(new ShortcutApiExceptionHandler()).build();

        client.get().uri("/api/v1/media/home").exchange().expectStatus().isUnauthorized();
        client.get().uri(builder -> builder.path("/api/v1/media/home").queryParam("q", "ФИЛЬМ").build())
                .headers(headers -> headers.setBearerAuth("test-token")).exchange().expectStatus().isOk()
                .expectBody().jsonPath("$[0].mediaId").isEqualTo("HomeMediaFileId1")
                .jsonPath("$[0].name").isEqualTo("Каталог/Фильм.mkv");
        client.get().uri("/api/v1/media/home/HomeMediaFileId1/link")
                .headers(headers -> headers.setBearerAuth("test-token")).exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.url").isEqualTo(homeFile.tailscaleUrl());
        client.get().uri("/api/v1/media/s3/s3id/link")
                .headers(headers -> headers.setBearerAuth("mcp-token")).exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.url").isEqualTo("https://example.test/signed");
        client.get().uri("/api/v1/media/home/missing/link")
                .headers(headers -> headers.setBearerAuth("test-token")).exchange().expectStatus().isNotFound();
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
