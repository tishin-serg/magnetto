package ru.xataaa.torrentbot.application;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import ru.xataaa.torrentbot.config.ShortcutApiProperties;
import ru.xataaa.torrentbot.downloadlink.DownloadLinkService;
import ru.xataaa.torrentbot.downloadlink.HomeDownloadLinkService;
import ru.xataaa.torrentbot.file.DownloadFile;
import ru.xataaa.torrentbot.file.DownloadFileRepository;
import ru.xataaa.torrentbot.media.HomeMediaLibraryFile;
import ru.xataaa.torrentbot.media.HomeWebdavMediaLibraryService;
import ru.xataaa.torrentbot.media.S3MediaLibraryService;
import ru.xataaa.torrentbot.job.DownloadJob;
import ru.xataaa.torrentbot.job.DownloadJobRepository;

@Service
@RequiredArgsConstructor
public class DownloadQueryService {
    private final DownloadJobRepository jobs;
    private final DownloadFileRepository files;
    private final DownloadLinkService links;
    private final S3MediaLibraryService s3;
    private final ShortcutApiProperties shortcutApiProperties;
    private final HomeWebdavMediaLibraryService homeMedia;
    private final HomeDownloadLinkService homeLinks;
    public List<DownloadJob> recent(Long chatId, int limit) { return jobs.findRecent(limit).stream().filter(j -> chatId.equals(j.getChatId())).toList(); }
    public DownloadJob owned(UUID id, Long chatId) { return jobs.findById(id).filter(j -> chatId.equals(j.getChatId())).orElse(null); }
    public List<DownloadFile> files(UUID id) { return files.findByJobId(id); }
    public List<String> readyLinks(DownloadJob job, List<DownloadFile> files) {
        boolean temporary = job.getDeliveryTarget() == DeliveryTarget.PHONE_S3_TEMP;
        return files.stream().flatMap(file -> {
            if (file.getS3ObjectKey() != null && !file.getS3ObjectKey().isBlank() && s3.isConfigured())
                return java.util.stream.Stream.of(temporary
                        ? s3.createTemporaryPresignedUrl(file.getS3ObjectKey(), shortcutApiProperties.temporaryS3Prefix())
                        : s3.createPresignedUrl(file.getS3ObjectKey()));
            return links.findActiveLinkForFile(file.getId()).map(link -> links.publicUrl(link)).stream();
        }).toList();
    }

    public List<MediaFileView> searchMedia(String library, String query, int limit) {
        if (limit < 1 || limit > 50) {
            throw new IllegalArgumentException("Media result limit must be between 1 and 50");
        }
        String needle = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        Stream<MediaFileView> entries = switch (library) {
            case "home" -> homeMedia.listFiles().stream().map(file ->
                    new MediaFileView(homeLinks.fileKey(file), file.relativePath(), file.sizeBytes()));
            case "s3" -> s3.listFiles().stream().map(file ->
                    new MediaFileView(s3.fileKey(file), file.fileName(), file.sizeBytes()));
            default -> throw new IllegalArgumentException("Unknown media library");
        };
        return entries.filter(file -> file.name().toLowerCase(Locale.ROOT).contains(needle)).limit(limit).toList();
    }

    public Optional<String> mediaLink(String library, String mediaId) {
        return switch (library) {
            case "home" -> homeLinks.findFileByKey(mediaId).map(HomeMediaLibraryFile::tailscaleUrl);
            case "s3" -> Optional.ofNullable(s3.findFileByKey(mediaId)).map(file -> s3.createPresignedUrl(file.objectKey()));
            default -> throw new IllegalArgumentException("Unknown media library");
        };
    }

    public record MediaFileView(String mediaId, String name, long sizeBytes) {}
}
