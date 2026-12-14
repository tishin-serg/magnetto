package ru.xataaa.torrentbot.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import ru.xataaa.torrentbot.application.DeliveryTarget;
import ru.xataaa.torrentbot.application.ExecutionTarget;
import ru.xataaa.torrentbot.common.DiskSpaceService;
import ru.xataaa.torrentbot.common.FileSizeFormatter;
import ru.xataaa.torrentbot.common.MagnetValidator;
import ru.xataaa.torrentbot.common.TimeProvider;
import ru.xataaa.torrentbot.config.AppProperties;
import ru.xataaa.torrentbot.preferences.DownloadPreferences;
import ru.xataaa.torrentbot.preferences.DownloadPreferencesRepository;
import ru.xataaa.torrentbot.speed.DownloadAlternativeRepository;
import ru.xataaa.torrentbot.telegram.TelegramMessageService;
import ru.xataaa.torrentbot.telegram.dto.TelegramMessageResponse;

class DownloadJobServiceTest {
    private static final long CHAT_ID = 42L;
    private static final String MAGNET = "magnet:?xt=urn:btih:0123456789012345678901234567890123456789";

    private final DownloadJobRepository repository = mock(DownloadJobRepository.class);
    private final DownloadOrchestrator orchestrator = mock(DownloadOrchestrator.class);
    private final AppProperties properties = mock(AppProperties.class);
    private final TelegramMessageService messages = mock(TelegramMessageService.class);
    private final DownloadPreferencesRepository preferences = mock(DownloadPreferencesRepository.class);
    private final DownloadJobService jobs = new DownloadJobService(properties, new MagnetValidator(), new TimeProvider(),
            repository, messages, orchestrator, mock(DiskSpaceService.class), new FileSizeFormatter(),
            preferences, mock(DownloadAlternativeRepository.class));

    @BeforeEach
    void allowDownload() {
        when(properties.isChatAllowed(CHAT_ID)).thenReturn(true);
        when(preferences.find(CHAT_ID)).thenReturn(DownloadPreferences.defaults());
        when(messages.sendText(eq(CHAT_ID), anyString())).thenReturn(new TelegramMessageResponse());
    }

    @ParameterizedTest
    @CsvSource({
            "HOME_PC, HOME_PC, HOME_LIBRARY",
            "VPS, VPS, TELEGRAM_OR_WEBDAV",
            "S3, VPS, S3_LIBRARY",
            "S3_LATER, VPS, S3_LIBRARY"
    })
    void createsTelegramJobWithExecutionAndDeliveryTargets(DownloadTarget target, ExecutionTarget execution,
            DeliveryTarget delivery) {
        jobs.startDownload(CHAT_ID, MAGNET, 1024, target);

        ArgumentCaptor<DownloadJob> saved = ArgumentCaptor.forClass(DownloadJob.class);
        verify(repository).save(saved.capture());
        DownloadJob job = saved.getValue();
        assertEquals(target, job.getDownloadTarget());
        assertEquals(execution, job.getExecutionTarget());
        assertEquals(delivery, job.getDeliveryTarget());
        verify(orchestrator).processJob(job.getId());
    }

    @Test
    void preservesExplicitShortcutDeliveryTarget() {
        UUID jobId = UUID.randomUUID();
        jobs.startDownload(jobId, CHAT_ID, MAGNET, 1024, DownloadTarget.S3, "Fixture", null, List.of(),
                UUID.randomUUID(), ExecutionTarget.VPS, DeliveryTarget.PHONE_S3_TEMP, null, null);

        ArgumentCaptor<DownloadJob> saved = ArgumentCaptor.forClass(DownloadJob.class);
        verify(repository).save(saved.capture());
        assertEquals(DeliveryTarget.PHONE_S3_TEMP, saved.getValue().getDeliveryTarget());
        verify(orchestrator).processJob(jobId);
    }
}
