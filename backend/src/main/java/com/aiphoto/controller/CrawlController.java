package com.aiphoto.controller;

import com.aiphoto.async.CrawlWorker;
import com.aiphoto.async.CrawlImportWorker;
import com.aiphoto.entity.CrawlAsset;
import com.aiphoto.entity.CrawlImportItem;
import com.aiphoto.entity.CrawlImageSkip;
import com.aiphoto.entity.CrawlJob;
import com.aiphoto.entity.CrawlPage;
import com.aiphoto.entity.CrawlRule;
import com.aiphoto.entity.CrawlSite;
import com.aiphoto.entity.User;
import com.aiphoto.repository.UserRepository;
import com.aiphoto.service.CrawlImportService;
import com.aiphoto.service.CrawlImageSkipService;
import com.aiphoto.service.CrawlService;
import com.aiphoto.service.CrawlSimilarityService;
import com.aiphoto.service.CrawlStagingStorageService;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/crawl")
@RequiredArgsConstructor
public class CrawlController {

    private final com.aiphoto.service.CrawlImportedCopiesService importedCopies;

    @PostMapping("/imported-copies/cleanup")
    public com.aiphoto.service.CrawlImportedCopiesService.Summary cleanupImportedCopies(Authentication authentication) {
        return importedCopies.cleanup(userId(authentication));
    }

    private final CrawlService crawlService;
    private final com.aiphoto.service.CrawlerExecutorService executors;
    private final com.aiphoto.service.CrawlAssetMediaService assetMediaService;
    private final CrawlWorker crawlWorker;
    private final CrawlImportWorker importWorker;
    private final CrawlImportService importService;
    private final CrawlStagingStorageService stagingStorage;
    private final CrawlSimilarityService similarityService;
    private final CrawlImageSkipService imageSkipService;
    private final UserRepository userRepository;
    private final com.aiphoto.service.CrawlerSettingsService crawlerSettingsService;
    private final com.aiphoto.repository.CrawlScanResultRepository scanResultRepository;

    private final com.aiphoto.service.CrawlStatisticsService statisticsService;

    private final com.aiphoto.repository.CrawlRetryRepository retryRepository;

    @GetMapping("/jobs/{jobId}/retries")
    public List<com.aiphoto.entity.CrawlRetry> retries(@PathVariable Long jobId, Authentication authentication) {
        crawlService.getJob(jobId, userId(authentication));
        return retryRepository.findByJobIdOrderByIdDesc(jobId);
    }

    @GetMapping("/statistics")
    public com.aiphoto.service.CrawlStatisticsService.Statistics statistics(
            Authentication authentication,
            @RequestParam(defaultValue = "DAY") String granularity,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE_TIME)
                    java.time.LocalDateTime start,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE_TIME)
                    java.time.LocalDateTime end,
            @RequestParam(required = false) String timezone) {
        return statisticsService.statistics(userId(authentication), granularity, start, end, timezone);
    }

    @GetMapping("/inspection-proxies")
    public List<com.aiphoto.service.CrawlerSettingsService.InspectionProxyView> inspectionProxies() {
        return crawlerSettingsService.inspectionProxies();
    }

    @PostMapping("/sites/inspect")
    public CrawlService.SiteInfo inspectSite(
            @RequestBody CrawlSite site, Authentication authentication) throws Exception {
        return crawlService.inspectSite(site, userId(authentication));
    }

    @GetMapping("/sites")
    public List<CrawlSite> listSites(Authentication authentication) {
        return crawlService.listSites(userId(authentication));
    }

    @PostMapping("/sites")
    public CrawlSite saveSite(@RequestBody CrawlSite site, Authentication authentication) {
        site.setId(null);
        return crawlService.saveSite(site, userId(authentication));
    }

    @PutMapping("/sites/{id}")
    public CrawlSite updateSite(
            @PathVariable Long id, @RequestBody CrawlSite site, Authentication authentication) {
        site.setId(id);
        return crawlService.saveSite(site, userId(authentication));
    }

    @GetMapping("/sites/{siteId}/rules")
    public List<CrawlRule> listRules(
            @PathVariable Long siteId, Authentication authentication) {
        return crawlService.listRules(siteId, userId(authentication));
    }

    @PostMapping("/rules")
    public CrawlRule saveRule(@RequestBody CrawlRule rule, Authentication authentication) {
        rule.setId(null);
        return crawlService.saveRule(rule, userId(authentication));
    }

    @PutMapping("/rules/{id}")
    public CrawlRule updateRule(
            @PathVariable Long id, @RequestBody CrawlRule rule, Authentication authentication) {
        rule.setId(id);
        return crawlService.saveRule(rule, userId(authentication));
    }

    @PostMapping("/rules/preview")
    public CrawlService.PreviewResult preview(
            @RequestBody CrawlRule rule,
            @RequestParam(required = false) String inspectionProxyMode,
            @RequestParam(required = false) Long inspectionProxyId,
            Authentication authentication) throws Exception {
        return crawlService.preview(rule, userId(authentication), inspectionProxyMode, inspectionProxyId);
    }

    @GetMapping("/jobs")
    public List<CrawlJob> listJobs(
            @RequestParam(required = false) String pageName, Authentication authentication) {
        return crawlService.listJobs(userId(authentication), pageName);
    }

    @PostMapping("/jobs")
    public ResponseEntity<Map<String, Object>> createJob(
            @RequestBody Map<String, Long> request, Authentication authentication) {
        CrawlJob job = crawlService.createJob(request.get("ruleId"), userId(authentication));
        crawlWorker.discover(job.getId());
        return ResponseEntity.accepted().body(Map.of("jobId", job.getId()));
    }

    @GetMapping("/jobs/{jobId}")
    public CrawlJob getJob(@PathVariable Long jobId, Authentication authentication) {
        return crawlService.getJob(jobId, userId(authentication));
    }

    @GetMapping("/jobs/{jobId}/image-progress")
    public CrawlService.ImageProgress imageProgress(
            @PathVariable Long jobId, Authentication authentication) {
        return crawlService.imageProgress(jobId, userId(authentication));
    }

    @PatchMapping("/jobs/{jobId}/priority")
    public CrawlJob updateJobPriority(@PathVariable Long jobId, Authentication authentication,
            @RequestBody JobPriorityRequest request) {
        return crawlService.updateJobPriority(jobId, userId(authentication), request.priority());
    }

    public record JobPriorityRequest(Integer priority) {}

    @PatchMapping("/jobs/priority")
    public List<CrawlJob> updateJobPriorities(Authentication authentication,
            @RequestBody BatchJobPriorityRequest request) {
        return crawlService.updateJobPriorities(request.jobIds(), userId(authentication), request.priority());
    }

    public record BatchJobPriorityRequest(List<Long> jobIds, Integer priority) {}

    @GetMapping("/jobs/{jobId}/scan-results")
    public ScanResults scanResults(@PathVariable Long jobId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size, Authentication authentication) {
        crawlService.getJob(jobId, userId(authentication));
        var results = scanResultRepository.findByJobIdOrderByIdAsc(jobId,
                PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 200))));
        return new ScanResults(results.getContent(), results.getTotalElements(),
                scanResultRepository.countByJobIdAndResult(jobId, "NEW"),
                scanResultRepository.countByJobIdAndResult(jobId, "DUPLICATE"));
    }

    public record ScanResults(List<com.aiphoto.entity.CrawlScanResult> content,
            long totalElements, long newCount, long duplicateCount) {}

    @GetMapping("/jobs/{jobId}/pages")
    public CrawlService.PageResult listPages(
            @PathVariable Long jobId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(required = false) String query,
            Authentication authentication) {
        return crawlService.listPages(
                jobId, userId(authentication), query,
                PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 200))));
    }

    @PatchMapping("/jobs/{jobId}/pages")
    public CrawlService.PageSelectionResult selectPages(
            @PathVariable Long jobId,
            @RequestBody PageSelectionRequest request,
            Authentication authentication) {
        return crawlService.setPagesIncluded(
                jobId, userId(authentication), request.ids(), request.included());
    }

    @PostMapping("/jobs/{jobId}/download")
    public ResponseEntity<Map<String, Object>> download(
            @PathVariable Long jobId, Authentication authentication) {
        crawlService.prepareDownload(jobId, userId(authentication));
        crawlWorker.download(jobId);
        return ResponseEntity.accepted().body(Map.of("jobId", jobId));
    }

    @PostMapping("/jobs/{jobId}/pause")
    public CrawlJob pause(@PathVariable Long jobId, Authentication authentication) {
        return crawlService.pause(jobId, userId(authentication));
    }

    @PostMapping("/jobs/{jobId}/cancel")
    public CrawlJob cancel(@PathVariable Long jobId, Authentication authentication) {
        return crawlService.cancel(jobId, userId(authentication));
    }

    @PostMapping("/jobs/{jobId}/resume")
    public ResponseEntity<Map<String, Object>> resume(
            @PathVariable Long jobId, Authentication authentication) {
        CrawlJob job = crawlService.prepareResumeOrRetry(jobId, userId(authentication));
        if (job.getPhase() == CrawlJob.Phase.DISCOVERY) crawlWorker.discover(jobId);
        else crawlWorker.download(jobId);
        return ResponseEntity.accepted().body(Map.of("jobId", jobId));
    }

    @GetMapping("/jobs/{jobId}/assets")
    public Page<CrawlAsset> listAssets(
            @PathVariable Long jobId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "60") int size,
            @RequestParam(required = false) CrawlAsset.Status status,
            @RequestParam(defaultValue = "false") boolean exactDuplicates,
            @RequestParam(defaultValue = "false") boolean similarOnly,
            @RequestParam(required = false) Long pageId,
            Authentication authentication) {
        return crawlService.listAssets(
                jobId, userId(authentication), status, exactDuplicates, similarOnly, pageId,
                PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 200))));
    }

    @GetMapping("/review/pages")
    public List<com.aiphoto.repository.CrawlAssetRepository.ReviewPageGroup> reviewPages(
            Authentication authentication) {
        return crawlService.reviewPageGroups(userId(authentication));
    }

    @GetMapping("/review/assets")
    public Page<CrawlAsset> reviewAssets(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "60") int size,
            @RequestParam(required = false) CrawlAsset.Status status,
            @RequestParam(defaultValue = "false") boolean exactDuplicates,
            @RequestParam(defaultValue = "false") boolean similarOnly,
            @RequestParam(required = false) Long sourcePageId,
            @RequestParam(required = false) Long jobId,
            @RequestParam(defaultValue = "NOT_IMPORTED") String importStatus,
            Authentication authentication) {
        return crawlService.listReviewAssets(userId(authentication), sourcePageId, jobId,
                status == null ? null : status.name(), importStatus, exactDuplicates, similarOnly,
                PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 200))));
    }

    @PostMapping("/jobs/{jobId}/assets/skip")
    public Map<String, Integer> skipAssets(
            @PathVariable Long jobId,
            @RequestBody SkipAssetsRequest request,
            Authentication authentication) {
        return Map.of("success", imageSkipService.addFromAssets(
                jobId, request.ids(), userId(authentication), request.reason()));
    }

    @GetMapping("/image-skips")
    public Page<CrawlImageSkip> listImageSkips(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(required = false) String query,
            Authentication authentication) {
        return imageSkipService.list(
                userId(authentication), query,
                PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 200))));
    }

    @GetMapping("/image-skips/{id}/thumbnail")
    public ResponseEntity<byte[]> skipThumbnail(@PathVariable Long id, Authentication authentication) throws Exception {
        return ResponseEntity.ok().contentType(org.springframework.http.MediaType.IMAGE_JPEG)
                .body(imageSkipService.thumbnail(id, userId(authentication)));
    }

    @DeleteMapping("/image-skips/{id}")
    public Map<String, Integer> deleteImageSkip(
            @PathVariable Long id, Authentication authentication) {
        imageSkipService.delete(id, userId(authentication));
        return Map.of("success", 1);
    }

    @PostMapping("/jobs/{jobId}/similarity")
    public CrawlSimilarityService.SimilarityResult analyzeSimilarity(
            @PathVariable Long jobId,
            @RequestParam(defaultValue = "8") int threshold,
            Authentication authentication) {
        return similarityService.analyze(jobId, userId(authentication), threshold);
    }

    @PostMapping("/jobs/{jobId}/assets/delete")
    public Map<String, Integer> deleteAssets(
            @PathVariable Long jobId,
            @RequestBody List<Long> ids,
            Authentication authentication) {
        return Map.of("success", crawlService.setAssetDeleted(
                ids, jobId, userId(authentication), true));
    }

    @PostMapping("/jobs/{jobId}/assets/delete-and-skip")
    public Map<String, Integer> deleteAndSkip(
            @PathVariable Long jobId,
            @RequestBody SkipAssetsRequest request,
            Authentication authentication) {
        return Map.of("success", imageSkipService.deleteAndSkip(
                jobId, request.ids(), userId(authentication), request.reason()));
    }

    @PostMapping("/jobs/{jobId}/assets/delete-downloaded")
    public Map<String, Integer> deleteDownloadedFiles(
            @PathVariable Long jobId, Authentication authentication) {
        return crawlService.deleteDownloadedFiles(jobId, userId(authentication));
    }

    @PostMapping("/jobs/{jobId}/assets/restore")
    public Map<String, Integer> restoreAssets(
            @PathVariable Long jobId,
            @RequestBody List<Long> ids,
            Authentication authentication) {
        return Map.of("success", crawlService.setAssetDeleted(
                ids, jobId, userId(authentication), false));
    }

    @PostMapping("/jobs/{jobId}/import")
    public CrawlImportService.ImportResult importAssets(
            @PathVariable Long jobId,
            @RequestBody ImportRequest request,
            Authentication authentication) {
        CrawlImportService.ImportResult result = importService.importAssets(
                jobId, request.ids(), userId(authentication), request.albumId(), request.tagIds(),
                request.idempotencyKey());
        if (result.status() == com.aiphoto.entity.CrawlImportBatch.Status.QUEUED
                || result.status() == com.aiphoto.entity.CrawlImportBatch.Status.RUNNING) {
            try {
                importWorker.process(result.batchId());
            } catch (org.springframework.core.task.TaskRejectedException exception) {
                // The persisted QUEUED batch will be retried by CrawlRecoveryService.
            }
        }
        return result;
    }

    @GetMapping("/imports/{batchId}")
    public CrawlImportService.BatchView getImportBatch(
            @PathVariable Long batchId, Authentication authentication) {
        return importService.getBatch(batchId, userId(authentication));
    }

    @GetMapping("/imports/{batchId}/items")
    public Page<CrawlImportItem> getImportBatchItems(
            @PathVariable Long batchId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(required = false) CrawlImportItem.Status status,
            Authentication authentication) {
        return importService.getBatchItems(
                batchId, userId(authentication), status,
                PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 200))));
    }

    @PostMapping("/jobs/{jobId}/import-preview")
    public CrawlImportService.ImportPreview previewImport(
            @PathVariable Long jobId,
            @RequestBody ImportRequest request,
            Authentication authentication) {
        return importService.preview(jobId, request.ids(), userId(authentication));
    }

    @PatchMapping("/jobs/{jobId}/assets")
    public Map<String, Integer> editAssets(
            @PathVariable Long jobId,
            @RequestBody EditAssetsRequest request,
            Authentication authentication) {
        return Map.of("success", crawlService.batchEditAssets(
                request.ids(), jobId, userId(authentication), request.note()));
    }

    @DeleteMapping("/jobs/{jobId}")
    public CrawlService.PurgeResult purgeJob(
            @PathVariable Long jobId, Authentication authentication) throws InterruptedException {
        Long ownerId = userId(authentication);
        CrawlJob job = crawlService.getJob(jobId, ownerId);
        if (job.getStatus() == CrawlJob.Status.RUNNING || job.getStatus() == CrawlJob.Status.QUEUED) {
            crawlService.cancel(jobId, ownerId);
        }
        executors.awaitJobRelease(jobId);
        return crawlService.purgeJob(jobId, ownerId);
    }

    @GetMapping("/assets/{assetId}/content")
    public ResponseEntity<byte[]> assetContent(
            @PathVariable Long assetId, Authentication authentication) throws Exception {
        CrawlAsset asset = crawlService.getAsset(assetId, userId(authentication));
        var content = assetMediaService.read(asset, false);
        return ResponseEntity.ok().contentType(content.type()).body(content.bytes());
    }

    @GetMapping("/assets/{assetId}/thumbnail")
    public ResponseEntity<byte[]> assetThumbnail(
            @PathVariable Long assetId,
            @RequestParam(defaultValue = "false") boolean bounded,
            Authentication authentication) throws Exception {
        CrawlAsset asset = crawlService.getAsset(assetId, userId(authentication));
        var content = assetMediaService.read(asset, true, bounded);
        return ResponseEntity.ok().contentType(content.type()).body(content.bytes());
    }

    private Long userId(Authentication authentication) {
        User user = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new IllegalArgumentException("用户不存在"));
        return user.getId();
    }

    public record ImportRequest(
            List<Long> ids, Long albumId, List<Long> tagIds, String idempotencyKey) {}
    public record EditAssetsRequest(List<Long> ids, String note) {}
    public record PageSelectionRequest(List<Long> ids, boolean included) {}
    public record SkipAssetsRequest(List<Long> ids, String reason) {}
}
