<script setup lang="ts">
import { hideImages } from '@/composables/imageVisibility'
import { defineAsyncComponent, computed, onMounted, onUnmounted, nextTick, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { onBeforeRouteLeave } from 'vue-router'
import {
  ArrowLeft, ArrowRight, CircleCheck, Close, Collection, Connection, Delete, Download, EditPen,
  FolderOpened, List, Loading, MagicStick, Picture, Plus, PriceTag, Refresh, Search, Setting, VideoPlay, View, Warning,
} from '@element-plus/icons-vue'
import { useCrawlerImageVisibility } from '@/composables/useCrawlerImageVisibility'
import { crawlApi } from '@/api/crawlApi'
import { createThumbnailQueue } from '@/utils/thumbnailQueue'
import { crawlJobProgress } from '@/utils/crawlProgress'
import { planTaskPurge, purgeTasks, selectTaskPage } from '@/utils/crawlPurge'
import http from '@/api/http'
import CrawlDiskGuardPanel from '@/components/CrawlDiskGuardPanel.vue'
import { settingApi } from '@/api/settingApi'
import { queueStaticFrame } from '@/utils/staticFrameQueue'
import StaticPhotoImage from '@/components/StaticPhotoImage.vue'
import SiteInspectionNetwork from '@/components/SiteInspectionNetwork.vue'
import CrawlWorkflowPanel from '@/components/CrawlWorkflowPanel.vue'
import CrawlTaskGallery from '@/components/CrawlTaskGallery.vue'
import '@/assets/crawler-actions.css'
import '@/assets/crawler-macos.css'
import type { InspectionProxy, CrawlImageProgress, CrawlSiteInfo, CrawlScanResults } from '@/api/crawlApi'
import type { CrawlImportBatch, CrawlImportItem } from '@/api/crawlApi'
import { albumApi } from '@/api/albumApi'
import { tagApi } from '@/api/tagApi'
import type { Album, CrawlAsset, CrawlImageSkip, CrawlJob, CrawlPage, CrawlRule, CrawlSite, Tag } from '@/types'

const CrawlStatisticsPanel = defineAsyncComponent(() => import('@/components/CrawlStatisticsPanel.vue'))
const statisticsPanel = ref<{ refresh: () => Promise<void> } | null>(null)

const { showCrawlerImages: crawlerImagesEnabled } = useCrawlerImageVisibility()
const showCrawlerImages = computed(() => !hideImages.value && crawlerImagesEnabled.value)

const inspectionProxies = ref<InspectionProxy[]>([])
const inspectionBusy = ref<'edit' | 'create' | ''>('')
const siteInfo = ref<CrawlSiteInfo | null>(null)
const createSiteInfo = ref<CrawlSiteInfo | null>(null)
const sites = ref<CrawlSite[]>([])
const importedCopiesCleaning = ref(false)
async function cleanupImportedCopies() {
  if (importedCopiesCleaning.value) return
  importedCopiesCleaning.value = true
  try {
    const { data } = await crawlApi.cleanupImportedCopies()
    const message = '已清理 ' + data.cleaned + ' 张图片的采集副本，跳过 ' + data.skipped + ' 张，失败 ' + data.failed + ' 张'
    if (data.failed || data.skipped) ElMessage.warning(message)
    else ElMessage.success(message)
    await refresh()
  } catch (error: any) { ElMessage.error(error?.response?.data?.message || '清理请求失败，可再次点击继续清理') }
  finally { importedCopiesCleaning.value = false }
}
const newCollectionVisible = ref(false)
const newCollectionSaving = ref(false)
const newCollectionSiteId = ref<number | null>(null)
const newCollectionUrl = ref('')
function openNewCollection() {
  newCollectionSiteId.value = activeSiteId.value || sites.value[0]?.id || null
  newCollectionUrl.value = ''
  newCollectionVisible.value = true
}
async function createCollection() {
  if (newCollectionSaving.value) return
  if (!newCollectionSiteId.value) { ElMessage.warning('请选择采集网站'); return }
  const url = newCollectionUrl.value.trim()
  try {
    const parsed = new URL(url)
    if (!['http:', 'https:'].includes(parsed.protocol) || parsed.username || parsed.password || url.length > 2048 || (parsed.port && !['80', '443'].includes(parsed.port))) throw new Error()
  } catch { ElMessage.warning('请输入标准端口的 HTTP/HTTPS 网页地址'); return }
  newCollectionSaving.value = true
  try {
    const { data } = await crawlApi.createCollection(newCollectionSiteId.value, url)
    newCollectionVisible.value = false
    openWorkflowJob(data)
    activeTab.value = 'tasks'
    ElMessage.success('采集任务已创建，等待执行')
  } catch (error: any) { ElMessage.error(error?.response?.data?.message || '创建采集任务失败') }
  finally { newCollectionSaving.value = false }
}
const rules = ref<CrawlRule[]>([])
const activeSiteId = ref<number | null>(null)
const jobs = ref<CrawlJob[]>([])
const priorityOptions = [
  { label: '最高', value: 100 }, { label: '高', value: 75 },
  { label: '普通', value: 50 }, { label: '低', value: 25 }, { label: '最低', value: 0 },
]
const selectedTaskIds = ref<number[]>([])
const batchTaskPriority = ref(75)
const batchPrioritySaving = ref(false)
const selectedTaskSet = computed(() => new Set(selectedTaskIds.value))
const pagePartlySelected = computed(() => paginatedJobs.value.some(job => selectedTaskSet.value.has(job.id))
  && !allPageTasksSelected.value)
const allPageTasksSelected = computed(() => paginatedJobs.value.length > 0
  && paginatedJobs.value.every(job => selectedTaskSet.value.has(job.id)))
function selectTask(id: number, selected: boolean) {
  selectedTaskIds.value = selected
    ? [...new Set([...selectedTaskIds.value, id])]
    : selectedTaskIds.value.filter(value => value !== id)
}
function selectPageTasks(selected: boolean) {
  selectedTaskIds.value = selectTaskPage(selectedTaskIds.value, paginatedJobs.value, selected)
}
async function updateSelectedTaskPriorities() {
  const ids = [...selectedTaskIds.value]
  if (!ids.length || batchPrioritySaving.value || prioritySaving.value.size) return
  batchPrioritySaving.value = true
  try {
    await crawlApi.updateJobPriorities(ids, batchTaskPriority.value === -1 ? null : batchTaskPriority.value)
    selectedTaskIds.value = []
    ElMessage.success(`已更新 ${ids.length} 个任务的优先级`)
    await loadJobs()
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.message || '批量更新优先级失败，请刷新后重试')
  } finally {
    batchPrioritySaving.value = false
  }
}
const prioritySaving = ref(new Set<number>())
const pages = ref<CrawlPage[]>([])
const assets = ref<CrawlAsset[]>([])
const retryHistory = ref<Array<{ id: number; retryType: string; queuedAt: string; startedAt: string | null; finishedAt: string | null; result: string; message: string | null }>>([])
function retryTime(value: string | null) { return value ? new Date(value).toLocaleString() : '—' }
function taskDuration(created: string, finished?: string | null) {
  const seconds = Math.max(0, Math.floor(((finished ? new Date(finished).getTime() : downloadClock.value) - new Date(created).getTime()) / 1000))
  return Math.floor(seconds / 3600) + ' 小时 ' + Math.floor(seconds % 3600 / 60) + ' 分 ' + seconds % 60 + ' 秒'
}
const activeJobId = ref<number | null>(null)
const selectedAssets = ref(new Set<number>())
const previewUrls = ref<string[]>([])
const previewImageUrls = ref<string[]>([])
const previewImageError = ref('')
const previewImages = reactive<Record<number, string>>({})
const missingThumbnails = reactive(new Set<number>())
const busy = ref('')
const siteDialogVisible = ref(false)
const siteConfigurationVisible = ref(false)
const siteConfigurationTab = ref<'basic' | 'rules' | 'scans' | 'queues'>('basic')
const siteConfigurationLoading = ref(false)
const siteSaveBusy = ref(false)
const albums = ref<Album[]>([])
const tags = ref<Tag[]>([])
const targetAlbumId = ref<number | null>(null)
const targetTagIds = ref<number[]>([])
const batchNote = ref('')
const assetPage = ref(0)
const reviewPageSizes = [20, 30, 50, 100, 200]
const assetTotal = ref(0)
const reviewSourcePageId = ref<number | null>(null)
const reviewSourcePages = ref<{ id: number; name: string | null; url: string; assetCount: number }[]>([])
const imageProgress = ref<CrawlImageProgress>({ total: 0, processed: 0, downloaded: 0, runningAsset: null, currentProxyName: null })
const downloadClock = ref(Date.now())
const downloadTimingReceivedAt = ref(Date.now())
const assetStatus = ref('')
const reviewImportStatus = ref<'ALL' | 'IMPORTED' | 'NOT_IMPORTED'>('NOT_IMPORTED')
const exactDuplicateOnly = ref(false)
const similarOnly = ref(false)
const similarityThreshold = ref(8)
const imageAnalysisVisible = ref(false)
const importBatchVisible = ref(false)
const batchOrganizeVisible = ref(false)
const pagePage = ref(0)
const pagePageSize = 50
const pageTotal = ref(0)
const includedPageTotal = ref(0)
const pageQuery = ref('')
const importPolling = new AbortController()
const recentImportBatch = ref<CrawlImportBatch | null>(null)
const recentImportItems = ref<CrawlImportItem[]>([])
const recentImportProgressCount = ref(0)
const importItemStatus = ref('')
const pendingImport = ref<{ signature: string; key: string } | null>(null)
const pendingImportAssetIds = ref(new Set<number>())
const imageSkips = ref<CrawlImageSkip[]>([])
const skipQuery = ref('')
const skipImageErrors = reactive(new Set<number>())
const skipThumbnailUrls = reactive<Record<number, string>>({})
const retentionMinutes = ref(60)
const retentionSaving = ref(false)
async function saveRetention() {
  retentionSaving.value = true
  try { await settingApi.update({ crawl_deleted_retention_minutes: String(retentionMinutes.value) }); ElMessage.success('已保存，对后续删除生效') }
  catch { ElMessage.error('清理时间保存失败') }
  finally { retentionSaving.value = false }
}
void settingApi.getAll().then(({ data }) => {
  const value = Number(data.crawl_deleted_retention_minutes)
  if (Number.isInteger(value) && value >= 1 && value <= 43200) retentionMinutes.value = value
}).catch(() => {})
function clearSkipThumbnails() {
  for (const key of Object.keys(skipThumbnailUrls)) { URL.revokeObjectURL(skipThumbnailUrls[Number(key)]); delete skipThumbnailUrls[Number(key)] }
}
const skipPage = ref(0)
const skipLoading = ref(false)
let skipRequest = 0
let skipThumbnailController: AbortController | undefined
const skipTotal = ref(0)
const pageAssetsDialogVisible = ref(false)
const taskDrawerVisible = ref(false)
const taskDetailTab = ref('images')
const scanResultPage = ref(0)
const scanResults = ref<CrawlScanResults>({ content: [], totalElements: 0, newCount: 0, duplicateCount: 0 })
async function changeScanResultPage(page: number) {
  scanResultPage.value = page - 1
  await loadJobDetail()
}
const taskAssetViewCacheKey = (() => {
  try {
    const user = JSON.parse(sessionStorage.getItem('user') || 'null') as { id?: number | string; username?: string } | null
    const identity = user?.id ?? user?.username
    return identity === undefined || identity === null || identity === '' ? null : `aiphoto:crawler-task-asset-view:${identity}`
  } catch {
    return null
  }
})()
function readTaskAssetView(): 'table' | 'cards' {
  if (!taskAssetViewCacheKey) return 'table'
  try { return localStorage.getItem(taskAssetViewCacheKey) === 'cards' ? 'cards' : 'table' }
  catch { return 'table' }
}
const taskAssetView = ref<'table' | 'cards'>(readTaskAssetView())
const reviewPageSizeCacheKey = taskAssetViewCacheKey?.replace('crawler-task-asset-view', 'crawler-review-page-size')
function readReviewPageSize() {
  try {
    const size = Number(reviewPageSizeCacheKey ? localStorage.getItem(reviewPageSizeCacheKey) : null)
    return reviewPageSizes.includes(size) ? size : 50
  } catch { return 50 }
}
const autoRefreshOptions = [
  { label: '3秒', value: 3000 }, { label: '5秒', value: 5000 },
  { label: '1分钟', value: 60000 }, { label: '5分钟', value: 300000 },
  { label: '30分钟', value: 1800000 },
]
const autoRefreshCacheKey = taskAssetViewCacheKey?.replace('crawler-task-asset-view', 'crawler-auto-refresh-interval')
function readAutoRefreshInterval() {
  try {
    const value = Number(autoRefreshCacheKey ? localStorage.getItem(autoRefreshCacheKey) : null)
    return autoRefreshOptions.some(option => option.value === value) ? value : 3000
  } catch { return 3000 }
}
const autoRefreshInterval = ref(readAutoRefreshInterval())
const reviewPageSize = ref(readReviewPageSize())
const assetPageSize = computed(() => taskDrawerVisible.value || activeTab.value !== 'review' ? 60 : reviewPageSize.value)
const recentImportProgress = computed(() => {
  if (!recentImportBatch.value?.requested) return 0
  if (['COMPLETED', 'PARTIAL', 'FAILED'].includes(recentImportBatch.value.status)) return 100
  return Math.min(100, Math.round(Math.max(recentImportProgressCount.value, recentImportBatch.value.success + recentImportBatch.value.skipped + recentImportBatch.value.fail) / recentImportBatch.value.requested * 100))
})
function changeReviewPageSize(size: number) {
  if (!reviewPageSizes.includes(size)) return
  thumbnailQueue.cancel()
  reviewRequest++
  reviewPageSize.value = size
  assetPage.value = 0
  selectedAssets.value = new Set()
  closePreviewViewer()
  if (reviewPageSizeCacheKey) {
    try { localStorage.setItem(reviewPageSizeCacheKey, String(size)) } catch { /* Keep the current selection in memory. */ }
  }
  void loadReviewData()
}
const taskGalleryJobId = ref<number | null>(null)
function openTaskGallery() {
  if (!previewViewerAsset.value || busy.value || previewViewerAction.value) return
  taskGalleryJobId.value = previewViewerAsset.value.jobId
}
function taskGallerySubmitted(batchId: number, ids: number[]) {
  if (previewViewerAsset.value && ids.includes(previewViewerAsset.value.id)) closePreviewViewer()
  pendingImportAssetIds.value = new Set([...pendingImportAssetIds.value, ...ids])
  void loadImportBatch(batchId, '').catch(() => {})
  void monitorImportBatches([batchId], new Map([[batchId, ids]]))
}
const previewViewerVisible = ref(false)
const previewViewerAsset = ref<CrawlAsset | null>(null)
const previewViewerSourcePageName = computed(() => {
  const sourceUrl = previewViewerAsset.value?.sourcePageUrl
  if (!sourceUrl) return '未知采集页'
  const page = reviewSourcePages.value.find(item => item.url === sourceUrl)
  return page?.name || page?.url || sourceUrl
})
const previewViewerIndex = ref(0)
const previewViewerUrl = ref('')
const previewViewerLoading = ref(false)
const previewViewerAction = ref<'import' | 'skip' | 'delete' | 'delete-ignore' | ''>('')
const previewViewerPages = reactive<Record<number, CrawlAsset[]>>({})
let previewViewerRequest = 0
let previewViewerObjectUrl = ''
let previewViewerController: AbortController | undefined
const taskKind = ref('')
const taskSiteId = ref<number>()
const taskStatus = ref<CrawlJob['status'] | ''>('')
const taskPageName = ref('')
const taskPageNameApplied = ref('')
const taskPageNameResults = ref<CrawlJob[] | null>(null)
const taskPageNameLoading = ref(false)
const taskPage = ref(1)
const taskPageSize = ref(20)
let taskPageNameRequest = 0
const filteredJobs = computed(() => (taskPageNameResults.value ?? jobs.value).filter(job =>
  (!taskSiteId.value || job.siteId === taskSiteId.value)
  && (!taskStatus.value || job.status === taskStatus.value)
  && (!taskKind.value || (taskKind.value === 'scan' ? !job.sourcePageId && ['DISCOVERY', 'AWAITING_CONFIRMATION'].includes(job.phase) : !!job.sourcePageId || ['DOWNLOAD', 'REVIEW'].includes(job.phase)))))
const paginatedJobs = computed(() => {
  const start = (taskPage.value - 1) * taskPageSize.value
  return filteredJobs.value.slice(start, start + taskPageSize.value)
})
const pageAssets = ref<CrawlAsset[]>([])
const pageAssetsTotal = ref(0)
const pageAssetsPage = ref(0)
const selectedSourcePage = ref<CrawlPage | null>(null)
const filteredImagesDialogVisible = ref(false)
const selectedFilteredPage = ref<CrawlPage | null>(null)
let pollTimer: ReturnType<typeof setInterval> | null = null
let downloadClockTimer: ReturnType<typeof setInterval> | null = null
let detailRequest = 0
let reviewRequest = 0
let reviewController: AbortController | undefined
const reviewLoading = ref(false)
let polling = false

type TabKey = 'statistics' | 'overview' | 'sites' | 'pages' | 'collected-pages' | 'tasks' | 'review' | 'skips'
const activeTab = ref<TabKey>('overview')
const statisticsVisited = ref(false)

const siteForm = reactive<CrawlSite>({
  discoveryUrls: '', inspectionProxyMode: 'DEFAULT', inspectionProxyId: null,
  name: '', startUrl: '', blockedHosts: '', maxListPages: 100, maxDetailPages: 1000,
  maxImages: 5000, maxFileBytes: 20 * 1024 * 1024, minRequestIntervalMillis: 1000, imageHostTimeoutThreshold: 3,
  scheduleEnabled: false, dailyScanTime: '03:00',
})

const createSiteForm = reactive<CrawlSite>({
  discoveryUrls: '', inspectionProxyMode: 'DEFAULT', inspectionProxyId: null,
  name: '', startUrl: '', blockedHosts: '', maxListPages: 100, maxDetailPages: 1000,
  maxImages: 5000, maxFileBytes: 20 * 1024 * 1024, minRequestIntervalMillis: 1000, imageHostTimeoutThreshold: 3,
  scheduleEnabled: false, dailyScanTime: '03:00',
})

const form = reactive<CrawlRule>({
  siteId: 0, name: '', enabled: false, detailSelector: '', detailUrlIncludes: '', detailUrlExcludes: '',
  nextSelector: '', imageSelector: 'img', imageAttributes: 'data-original,data-src,srcset,src',
  imageUrlIncludes: '', imageUrlExcludes: '', detailNextSelector: '', maxPagesPerDetail: 20,
})

const activeJob = computed(() => jobs.value.find(job => job.id === activeJobId.value) || null)
const taskImageAssets = computed(() => {
  const running = imageProgress.value.runningAsset
  return running && !assets.value.some(asset => asset.id === running.id)
    ? [running, ...assets.value]
    : assets.value
})
const activeJobs = computed(() => jobs.value.filter(job => ['QUEUED', 'RUNNING'].includes(job.status)))
const failedJobs = computed(() => jobs.value.filter(job => ['FAILED', 'PARTIAL'].includes(job.status)))
const reviewJobs = computed(() => jobs.value.filter(job => job.phase === 'REVIEW'))
const totalDownloaded = computed(() => jobs.value.reduce((total, job) => total + job.imagesDownloaded, 0))
const recentJobs = computed(() => jobs.value.slice(0, 6))
const tabOptions = computed(() => [
  { label: '采集概览', value: 'overview' },
  { label: '采集统计', value: 'statistics' },
  { label: sites.value.length ? `采集网站  ${sites.value.length}` : '采集网站', value: 'sites' },
  { label: '待采集页', value: 'pages' },
  { label: '采集页', value: 'collected-pages' },
  { label: activeJobs.value.length ? `采集任务  ${activeJobs.value.length}` : '采集任务', value: 'tasks' },
  { label: reviewJobs.value.length ? `待整理区  ${reviewJobs.value.length}` : '待整理区', value: 'review' },
  { label: imageSkips.value.length ? `跳过管理  ${skipTotal.value}` : '跳过管理', value: 'skips' },
])
const metrics = computed(() => [
  { label: '采集网站', value: sites.value.length, note: `${sites.value.length ? '已配置来源' : '等待配置'}`, icon: Connection },
  { label: '运行中任务', value: activeJobs.value.length, note: `${jobs.value.length} 个历史任务`, icon: List },
  { label: '已下载图片', value: totalDownloaded.value, note: `${reviewJobs.value.length} 个任务待整理`, icon: Collection },
  { label: '需要关注', value: failedJobs.value.length, note: failedJobs.value.length ? '可进入任务页重试' : '当前运行正常', icon: Warning },
])
const reviewAssets = computed(() => assets.value.filter(asset => asset.status !== 'DELETED' && !pendingImportAssetIds.value.has(asset.id)))
const deletedAssets = computed(() => assets.value.filter(asset => asset.status === 'DELETED'))
const duplicateHashes = computed(() => {
  return new Set(reviewAssets.value
    .filter(asset => asset.fileHashMd5 && asset.exactDuplicateCount > 1)
    .map(asset => asset.fileHashMd5))
})

async function loadInspectionProxies() {
  try { inspectionProxies.value = (await crawlApi.inspectionProxies()).data }
  catch { ElMessage.error('代理列表加载失败，请重试') }
}

async function inspectSite(target: 'edit' | 'create') {
  if (inspectionBusy.value) return
  const model = target === 'edit' ? siteForm : createSiteForm
  const snapshot = { ...model }
  inspectionBusy.value = target
  try {
    const { data } = await crawlApi.inspectSite(snapshot)
    if (model.id !== snapshot.id || model.startUrl !== snapshot.startUrl || model.blockedHosts !== snapshot.blockedHosts
      || model.inspectionProxyMode !== snapshot.inspectionProxyMode
      || model.inspectionProxyId !== snapshot.inspectionProxyId) return
    if (target === 'edit') siteInfo.value = data
    else createSiteInfo.value = data
    if (!model.name && data.title) model.name = data.title.slice(0, 200)
    ElMessage.success('已获取网站信息')
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.message || '获取网站信息失败')
  } finally { inspectionBusy.value = '' }
}

watch(() => [siteForm.id, siteForm.startUrl, siteForm.discoveryUrls, siteForm.blockedHosts, siteForm.inspectionProxyMode, siteForm.inspectionProxyId],
  () => { siteInfo.value = null; previewUrls.value = []; previewImageUrls.value = []; previewImageError.value = '' })
watch(() => [createSiteForm.startUrl, createSiteForm.blockedHosts, createSiteForm.inspectionProxyMode, createSiteForm.inspectionProxyId],
  () => { createSiteInfo.value = null })

async function loadSites() {
  sites.value = (await crawlApi.sites()).data
  if (!activeSiteId.value && sites.value.length) await selectSite(sites.value[0])
}
async function loadRules(preferredRuleId?: number) {
  if (!activeSiteId.value) { rules.value = []; return }
  rules.value = (await crawlApi.rules(activeSiteId.value)).data
  const selected = rules.value.find(rule => rule.id === preferredRuleId)
    || rules.value.find(rule => rule.enabled) || rules.value[0]
  if (selected) useRule(selected)
  else newRule()
}
async function loadJobs() {
  jobs.value = (await crawlApi.jobs()).data
  if (!activeJobId.value && jobs.value.length) activeJobId.value = jobs.value[0].id
  if (taskPageNameApplied.value) await loadTaskPageNameResults(taskPageNameApplied.value, false)
}

async function loadTaskPageNameResults(pageName: string, interactive = true) {
  const request = ++taskPageNameRequest
  if (interactive) taskPageNameLoading.value = true
  try {
    const { data } = await crawlApi.jobs(pageName)
    if (request === taskPageNameRequest) taskPageNameResults.value = data
  } catch (error: any) {
    if (interactive && request === taskPageNameRequest) {
      ElMessage.error(error?.response?.data?.message || '按页面名称搜索任务失败')
    }
  } finally {
    if (request === taskPageNameRequest) taskPageNameLoading.value = false
  }
}

async function searchTasksByPageName() {
  const pageName = taskPageName.value.trim()
  taskPageNameApplied.value = pageName
  taskPage.value = 1
  if (!pageName) {
    taskPageNameRequest++
    taskPageNameResults.value = null
    taskPageNameLoading.value = false
    return
  }
  taskPageNameResults.value = []
  await loadTaskPageNameResults(pageName)
}

function clearTaskPageNameSearch() {
  taskPageName.value = ''
  taskPageNameApplied.value = ''
  taskPageNameRequest++
  taskPageNameResults.value = null
  taskPageNameLoading.value = false
  taskPage.value = 1
}

function resetTaskFilters() {
  taskKind.value = ''
  taskSiteId.value = undefined
  taskStatus.value = ''
  clearTaskPageNameSearch()
}

async function updateJobPriority(job: CrawlJob, priority: number | null) {
  prioritySaving.value = new Set([...prioritySaving.value, job.id])
  try {
    await crawlApi.updateJobPriority(job.id, priority === -1 ? null : priority)
    await loadJobs()
    ElMessage.success('任务优先级已更新')
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.message || '更新优先级失败')
  } finally {
    prioritySaving.value = new Set([...prioritySaving.value].filter(id => id !== job.id))
  }
}
const reviewPagesLoading = ref(false)
const reviewPageOptions = computed(() => reviewSourcePages.value.map(page => ({
  value: page.id, label: `${page.name || page.url}（${page.assetCount} 张）`,
})))
async function loadReviewSourceOptions(open: boolean) {
  if (!open || reviewPagesLoading.value) return
  reviewPagesLoading.value = true
  try {
    const { data } = await crawlApi.reviewPages()
    reviewSourcePages.value = data
  } catch { /* Keep existing options if the statistics request fails. */ }
  finally { reviewPagesLoading.value = false }
}

async function loadReviewData() {
  if (previewViewerVisible.value) return
  const request = ++reviewRequest
  reviewController?.abort()
  const controller = new AbortController()
  reviewController = controller
  reviewLoading.value = true
  try {
    const assetsResult = await crawlApi.reviewAssets(assetPage.value, assetPageSize.value, assetStatus.value,
      exactDuplicateOnly.value, similarOnly.value, reviewSourcePageId.value, reviewImportStatus.value, controller.signal)
    if (request !== reviewRequest) return
    const lastPage = Math.max(0, assetsResult.data.totalPages - 1)
    if (assetPage.value > lastPage) {
      assetPage.value = lastPage
      await loadReviewData()
      return
    }
    const visibleAssets = assetsResult.data.content.filter(asset => !pendingImportAssetIds.value.has(asset.id))
    let nextPage = assetPage.value + 1
    while (visibleAssets.length < assetPageSize.value && nextPage < assetsResult.data.totalPages) {
      const { data } = await crawlApi.reviewAssets(nextPage++, assetPageSize.value, assetStatus.value,
        exactDuplicateOnly.value, similarOnly.value, reviewSourcePageId.value, reviewImportStatus.value, controller.signal)
      if (request !== reviewRequest) return
      visibleAssets.push(...data.content.filter(asset => !pendingImportAssetIds.value.has(asset.id)))
    }
    assets.value = visibleAssets.slice(0, assetPageSize.value)
    assetTotal.value = assetsResult.data.totalElements
    const currentIds = new Set(assets.value.map(asset => asset.id))
    selectedAssets.value = new Set([...selectedAssets.value].filter(id => currentIds.has(id)))
    for (const id of missingThumbnails) if (!currentIds.has(id)) missingThumbnails.delete(id)
    for (const key of Object.keys(previewImages)) {
      const id = Number(key)
      if (!currentIds.has(id)) {
        URL.revokeObjectURL(previewImages[id])
        delete previewImages[id]
      }
    }
    void loadPreviews()
  } catch (error: any) {
    if (request === reviewRequest && !controller.signal.aborted) ElMessage.error(error?.response?.data?.message || '待整理图片加载失败')
  } finally {
    if (reviewController === controller) {
      reviewController = undefined
      reviewLoading.value = false
    }
  }
}
async function reloadVisibleAssets() {
  if (previewViewerVisible.value) return
  if (activeTab.value === 'review' && !taskDrawerVisible.value) await loadReviewData()
  else await loadJobDetail()
}
async function loadImageSkips() {
  if (activeTab.value !== 'skips') return
  const request = ++skipRequest
  skipThumbnailController?.abort()
  skipLoading.value = true
  try {
    const { data } = await crawlApi.imageSkips(skipPage.value, 50, skipQuery.value)
    if (request !== skipRequest) return
    skipTotal.value = data.totalElements
    const lastPage = Math.max(0, Math.ceil(data.totalElements / 50) - 1)
    if (skipPage.value > lastPage) {
      skipPage.value = lastPage
      await loadImageSkips()
      return
    }
    skipImageErrors.clear()
    clearSkipThumbnails()
    imageSkips.value = data.content
    if (hideImages.value || activeTab.value !== 'skips') return
    const controller = new AbortController()
    skipThumbnailController = controller
    for (const skip of data.content) void queueStaticFrame(async () => {
      if (hideImages.value || controller.signal.aborted) return
      try {
        const response = await http.get<Blob>('/crawl/image-skips/' + skip.id + '/thumbnail', { responseType: 'blob', signal: controller.signal })
        if (!controller.signal.aborted) skipThumbnailUrls[skip.id] = URL.createObjectURL(response.data)
      } catch { if (!controller.signal.aborted) skipImageErrors.add(skip.id) }
    })
  } catch {
    if (request === skipRequest) ElMessage.error('跳过图片加载失败，请重试')
  } finally {
    if (request === skipRequest) skipLoading.value = false
  }
}

async function refresh() {
  if (activeTab.value === 'review' && !taskDrawerVisible.value) {
    await loadReviewData()
    return
  }
  await Promise.all([loadSites(), loadJobs(), loadImageSkips()])
  if (activeTab.value === 'statistics') await statisticsPanel.value?.refresh()
  else if (taskDrawerVisible.value) await loadJobDetail()
}

function openJob(job: CrawlJob, tab: TabKey = 'tasks') {
  const index = jobs.value.findIndex(item => item.id === job.id)
  if (index < 0) jobs.value.unshift(job)
  else jobs.value[index] = job
  activeJobId.value = job.id
  activeTab.value = tab
  if (tab === 'tasks') taskDrawerVisible.value = true
}

function openWorkflowJob(job: CrawlJob) {
  const index = jobs.value.findIndex(item => item.id === job.id)
  if (index < 0) jobs.value.unshift(job)
  else jobs.value[index] = job
  activeJobId.value = job.id
  taskDrawerVisible.value = true
  void loadJobDetail()
}

const jobProgress = crawlJobProgress

function detailProgress(job: CrawlJob) {
  return crawlJobProgress(job, imageProgress.value)
}

function assetStatusLabel(asset: CrawlAsset) {
  if (asset.status === 'RUNNING' && activeJob.value?.status === 'PAUSED') return '任务已暂停，等待恢复'
  if (asset.status === 'RUNNING' && activeJob.value?.status !== 'RUNNING') return '下载已中断'
  return ({ PENDING: '待下载', RUNNING: '正在下载', DOWNLOADED: '已下载', FAILED: '下载失败', SKIPPED: '已跳过', DELETED: '已删除', DUPLICATE: '重复图片', IMPORTED: '已入库' } as const)[asset.status]
}

function imageIsDownloading(asset: CrawlAsset) {
  return activeJob.value?.status === 'RUNNING' && asset.status === 'RUNNING'
    && asset.downloadStartedAtMillis != null && asset.downloadDurationMillis == null
}

function imageElapsedLabel(asset: CrawlAsset) {
  let elapsed = asset.downloadDurationMillis ?? asset.downloadElapsedMillis
  if (elapsed == null) return '—'
  if (imageIsDownloading(asset)) elapsed += Math.max(0, downloadClock.value - downloadTimingReceivedAt.value)
  const tenths = Math.floor(Math.max(0, elapsed) / 100)
  const seconds = Math.floor(tenths / 10) % 60
  const minutes = Math.floor(tenths / 600) % 60
  const hours = Math.floor(tenths / 36000)
  return `${hours ? `${hours}:` : ''}${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}.${tenths % 10}`
}

watch(() => taskDrawerVisible.value && taskImageAssets.value.some(imageIsDownloading), running => {
  if (downloadClockTimer) clearInterval(downloadClockTimer)
  downloadClockTimer = null
  downloadClock.value = Date.now()
  if (running) downloadClockTimer = setInterval(() => { downloadClock.value = Date.now() }, 100)
})

function filteredImageRows(page: CrawlPage | null) {
  if (!page?.filteredImagesJson) return [] as { url: string; reason: string }[]
  try {
    const rows = JSON.parse(page.filteredImagesJson) as { url?: unknown; reason?: unknown }[]
    return Array.isArray(rows) ? rows.filter((row): row is { url: string; reason: string } =>
      typeof row?.url === 'string' && typeof row?.reason === 'string') : []
  } catch {
    return []
  }
}

function openFilteredImages(page: CrawlPage) {
  selectedFilteredPage.value = page
  filteredImagesDialogVisible.value = true
}

function statusLabel(status: CrawlJob['status']) {
  return ({ QUEUED: '等待中', RUNNING: '运行中', PAUSED: '已暂停', COMPLETED: '已完成', PARTIAL: '部分成功', FAILED: '失败', CANCELLED: '已取消' } as const)[status]
}

function statusType(status: CrawlJob['status']) {
  if (status === 'COMPLETED') return 'success'
  if (status === 'FAILED' || status === 'CANCELLED') return 'danger'
  if (status === 'PARTIAL' || status === 'PAUSED') return 'warning'
  return 'primary'
}

function phaseLabel(phase: CrawlJob['phase']) {
  return ({ DISCOVERY: '发现链接', AWAITING_CONFIRMATION: '等待确认', DOWNLOAD: '下载图片', REVIEW: '待整理' } as const)[phase]
}

function formatTime(value?: string) {
  if (!value) return '—'
  return new Intl.DateTimeFormat('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' }).format(new Date(value))
}

async function loadJobDetail() {
  if (!activeJobId.value || !taskDrawerVisible.value) return
  const jobId = activeJobId.value
  const request = ++detailRequest
  const [jobResult, pageResult, assetResult, progressResult, scanResult, retriesResult] = await Promise.all([
    crawlApi.job(jobId),
    crawlApi.pages(jobId, pagePage.value, pagePageSize, pageQuery.value),
    crawlApi.assets(jobId, assetPage.value, assetPageSize.value),
    taskDrawerVisible.value ? crawlApi.imageProgress(jobId) : Promise.resolve(null),
    taskDrawerVisible.value && activeJob.value && ['DISCOVERY', 'AWAITING_CONFIRMATION'].includes(activeJob.value.phase)
      ? crawlApi.scanResults(jobId, scanResultPage.value) : Promise.resolve(null),
    crawlApi.retries(jobId),
  ])
  if (request !== detailRequest || jobId !== activeJobId.value || !taskDrawerVisible.value) return
  retryHistory.value = retriesResult.data
  if (scanResult) scanResults.value = scanResult.data
  const index = jobs.value.findIndex(job => job.id === jobResult.data.id)
  if (index >= 0) jobs.value[index] = jobResult.data
  pages.value = pageResult.data.content
  pageTotal.value = pageResult.data.totalElements
  includedPageTotal.value = pageResult.data.includedElements
  if (assetResult) {
    assets.value = assetResult.data.content
    assetTotal.value = assetResult.data.totalElements
  }
  imageProgress.value = progressResult?.data || { total: 0, processed: 0, downloaded: 0, runningAsset: null, currentProxyName: null }
  downloadTimingReceivedAt.value = Date.now()
  downloadClock.value = downloadTimingReceivedAt.value
  for (const key of Object.keys(previewImages)) {
    const id = Number(key)
    if (!assets.value.some(asset => asset.id === id)) {
      URL.revokeObjectURL(previewImages[id])
      delete previewImages[id]
    }
  }
  selectedAssets.value = new Set([...selectedAssets.value].filter(id => assets.value.some(asset => asset.id === id)))
  await loadPreviews()
}

watch(hideImages, hidden => {
  if (hidden) {
    skipThumbnailController?.abort()
    clearSkipThumbnails()
  } else {
    void loadImageSkips()
  }
})

watch(showCrawlerImages, visible => {
  if (!visible) {
    taskGalleryJobId.value = null
    thumbnailQueue.cancel()
    closePreviewViewer()
    for (const key of Object.keys(previewImages)) {
      URL.revokeObjectURL(previewImages[Number(key)])
      delete previewImages[Number(key)]
    }
  } else {
    void loadPreviews()
    if (pageAssetsDialogVisible.value) void loadPageAssets()
  }
})

watch([assetStatus, reviewImportStatus, reviewSourcePageId, exactDuplicateOnly, similarOnly, activeJobId], () => thumbnailQueue.cancel())

const previewSkippedUrls = reactive(new Set<string>())
const previewFilmstrip = ref<HTMLElement | null>(null)
const previewNearbyImages = computed(() => {
  if (!previewViewerVisible.value) return []
  const items: { asset: CrawlAsset; index: number }[] = []
  const start = Math.max(0, previewViewerIndex.value - 8)
  const end = Math.min(assetTotal.value - 1, previewViewerIndex.value + 8)
  for (let index = start; index <= end; index++) {
    const asset = previewViewerPages[Math.floor(index / assetPageSize.value)]?.[index % assetPageSize.value]
    if (asset && !previewSkippedUrls.has(asset.normalizedUrl)) items.push({ asset, index })
  }
  return items
})
watch(previewNearbyImages, async items => {
  for (const item of items) if (!previewImages[item.asset.id]) void thumbnailQueue.enqueue(item.asset.id)
  await nextTick()
  const strip = previewFilmstrip.value
  const active = strip?.querySelector<HTMLElement>('[aria-current="true"]')
  if (strip && active) strip.scrollTo({ left: active.offsetLeft - strip.clientWidth / 2 + active.offsetWidth / 2, behavior: 'smooth' })
}, { flush: 'post' })
function selectPreviewThumbnail(index: number) {
  if (previewViewerAction.value || busy.value) return
  const asset = previewViewerPages[Math.floor(index / assetPageSize.value)]?.[index % assetPageSize.value]
  if (asset) void loadPreviewViewerAsset(asset, index)
}

function thumbnailStillWanted(id: number) {
  return showCrawlerImages.value && (previewNearbyImages.value.some(item => item.asset.id === id) || assets.value.some(asset => asset.id === id)
    || (pageAssetsDialogVisible.value && pageAssets.value.some(asset => asset.id === id)))
}
const thumbnailQueue = createThumbnailQueue(async (id, signal) => {
  if (!thumbnailStillWanted(id) || previewImages[id] || missingThumbnails.has(id)) return
  try {
    const { data } = await crawlApi.thumbnail(id, signal, true)
    if (!signal.aborted && thumbnailStillWanted(id)) previewImages[id] = URL.createObjectURL(data)
  } catch (error: any) {
    if (!signal.aborted && error?.response?.status === 404) missingThumbnails.add(id)
  }
})
const nearbyReviewAssets = new Set<number>()
const reviewThumbnailElements = new Map<Element, number>()
let reviewThumbnailObserver: IntersectionObserver | undefined

function queueReviewThumbnail(id: number) {
  if (!showCrawlerImages.value || taskDrawerVisible.value || activeTab.value !== 'review') return
  const asset = reviewAssets.value.find(item => item.id === id)
  if (asset && canLoadThumbnail(asset)) void thumbnailQueue.enqueue(id)
}

const vReviewThumbnail = {
  mounted(el: HTMLElement, { value: id }: { value: number }) {
    if (typeof IntersectionObserver === 'undefined') {
      nearbyReviewAssets.add(id)
      queueReviewThumbnail(id)
      return
    }
    reviewThumbnailObserver ??= new IntersectionObserver(entries => {
      for (const entry of entries) {
        const assetId = reviewThumbnailElements.get(entry.target)
        if (assetId === undefined) continue
        if (entry.isIntersecting) {
          nearbyReviewAssets.add(assetId)
          queueReviewThumbnail(assetId)
        } else {
          nearbyReviewAssets.delete(assetId)
        }
      }
    }, { rootMargin: '200px' })
    reviewThumbnailElements.set(el, id)
    reviewThumbnailObserver.observe(el)
  },
  beforeUnmount(el: HTMLElement, { value: id }: { value: number }) {
    reviewThumbnailObserver?.unobserve(el)
    reviewThumbnailElements.delete(el)
    nearbyReviewAssets.delete(id)
  },
}

function canPreviewAsset(asset: CrawlAsset) {
  return ['DOWNLOADED', 'IMPORTED', 'DUPLICATE'].includes(asset.status)
}
function canLoadThumbnail(asset: CrawlAsset) {
  return canPreviewAsset(asset) && !previewImages[asset.id] && !missingThumbnails.has(asset.id)
}

async function loadPreviews() {
  if (!showCrawlerImages.value) return
  if (!taskDrawerVisible.value && activeTab.value === 'review') {
    for (const id of nearbyReviewAssets) queueReviewThumbnail(id)
    return
  }
  const wanted = assets.value.filter(canLoadThumbnail)
  await Promise.all(wanted.map(asset => thumbnailQueue.enqueue(asset.id)))
}

function revokePreviewViewerObjectUrl() {
  if (previewViewerObjectUrl) URL.revokeObjectURL(previewViewerObjectUrl)
  previewViewerObjectUrl = ''
  previewViewerUrl.value = ''
}

let previewSession = 0
const previewPageRequests = new Map<number, Promise<CrawlAsset[]>>()
const previewRemovedIndices = new Set<number>()
async function ensurePreviewPage(page: number): Promise<CrawlAsset[]> {
  if (previewViewerPages[page]) return previewViewerPages[page]
  const pending = previewPageRequests.get(page)
  if (pending) return pending
  const session = previewSession
  const size = assetPageSize.value
  const removed = [...previewRemovedIndices].filter(index => index < page * size).length
  const offset = Math.max(0, page * size - removed)
  const firstPage = Math.floor(offset / size)
  const skip = offset % size
  const fetchPage = async (number: number) => (taskDrawerVisible.value && activeJobId.value
    ? await crawlApi.assets(activeJobId.value, number, size)
    : await crawlApi.reviewAssets(number, size, assetStatus.value, exactDuplicateOnly.value,
      similarOnly.value, reviewSourcePageId.value, reviewImportStatus.value)).data.content
  const promise = (async () => {
    const first = await fetchPage(firstPage)
    const items = skip ? [...first, ...await fetchPage(firstPage + 1)].slice(skip, skip + size) : first
    if (session === previewSession && previewViewerVisible.value) previewViewerPages[page] = items
    return items
  })()
  previewPageRequests.set(page, promise)
  try { return await promise }
  finally { if (session === previewSession) previewPageRequests.delete(page) }
}
function prefetchPreviewPage(index: number) {
  const size = assetPageSize.value
  if (index % size < Math.max(0, size - 10)) return
  const next = Math.floor(index / size) + 1
  if (next * size < assetTotal.value) void ensurePreviewPage(next).catch(() => { /* Navigation retries failed prefetch. */ })
}

async function loadPreviewViewerAsset(asset: CrawlAsset, index: number) {
  if (!showCrawlerImages.value) return
  previewViewerIndex.value = index
  prefetchPreviewPage(index)
  previewViewerAsset.value = asset
  previewViewerRequest += 1
  const request = previewViewerRequest
  previewViewerController?.abort()
  const controller = new AbortController()
  previewViewerController = controller
  revokePreviewViewerObjectUrl()
  previewViewerUrl.value = previewImages[asset.id] || ''
  previewViewerLoading.value = true
  try {
    if (!previewViewerUrl.value) {
      void crawlApi.thumbnail(asset.id, controller.signal, true).then(({ data }) => {
        if (request !== previewViewerRequest || previewViewerUrl.value) return
        previewViewerObjectUrl = URL.createObjectURL(data)
        previewViewerUrl.value = previewViewerObjectUrl
      }).catch(() => { /* The original can still load if the thumbnail fails. */ })
    }
    const { data } = await crawlApi.content(asset.id, controller.signal)
    const objectUrl = URL.createObjectURL(data)
    if (!showCrawlerImages.value || request !== previewViewerRequest || !previewViewerVisible.value) {
      URL.revokeObjectURL(objectUrl)
      return
    }
    revokePreviewViewerObjectUrl()
    previewViewerObjectUrl = objectUrl
    previewViewerUrl.value = objectUrl
  } catch {
    if (request === previewViewerRequest && previewViewerVisible.value) {
      previewViewerUrl.value ||= previewImages[asset.id] || ''
    }
  } finally {
    if (request === previewViewerRequest) previewViewerLoading.value = false
  }
}

function openAssetPreview(asset: CrawlAsset) {
  const indexInPage = assets.value.findIndex(item => item.id === asset.id)
  if (!showCrawlerImages.value || indexInPage < 0 || !canPreviewAsset(asset)) return
  reviewRequest++
  reviewController?.abort()
  previewSession++
  previewPageRequests.clear()
  previewRemovedIndices.clear()
  previewSkippedUrls.clear()
  Object.keys(previewViewerPages).forEach(key => delete previewViewerPages[Number(key)])
  previewViewerPages[assetPage.value] = assets.value.slice()
  previewViewerVisible.value = true
  void loadPreviewViewerAsset(asset, assetPage.value * assetPageSize.value + indexInPage)
}

async function importPreviewAsset() {
  const asset = previewViewerAsset.value
  if (!asset || asset.status !== 'DOWNLOADED' || pendingImportAssetIds.value.has(asset.id) || previewViewerAction.value) return
  previewViewerAction.value = 'import'
  try {
    await Promise.all([...previewPageRequests.values()])
    await importSelected([asset.id], asset)
  }
  finally { previewViewerAction.value = '' }
}

async function skipPreviewAsset() {
  const asset = previewViewerAsset.value
  if (!asset || asset.status !== 'DOWNLOADED' || pendingImportAssetIds.value.has(asset.id) || previewViewerAction.value) return
  previewViewerAction.value = 'skip'
  try { await skipSelectedNextTime([asset.id]) }
  finally { previewViewerAction.value = '' }
}

async function deletePreviewAsset(ignore: boolean) {
  const asset = previewViewerAsset.value
  if (!asset || asset.status !== 'DOWNLOADED' || pendingImportAssetIds.value.has(asset.id) || previewViewerAction.value) return
  previewViewerAction.value = ignore ? 'delete-ignore' : 'delete'
  try {
    await Promise.all([...previewPageRequests.values()])
    const nextIndex = previewViewerIndex.value + 1
    const nextPage = Math.floor(nextIndex / assetPageSize.value)
    if (nextIndex < assetTotal.value) await ensurePreviewPage(nextPage)
    if (ignore) {
      const { data } = await crawlApi.skipAssets(asset.jobId, [asset.id], '用户选择删除并忽略')
      if (!data.success) throw new Error('加入忽略清单失败')
      previewSkippedUrls.add(asset.normalizedUrl)
      void loadImageSkips()
    }
    const { data } = await crawlApi.deleteAssets(asset.jobId, [asset.id])
    if (!data.success) throw new Error(ignore ? '已加入忽略清单，但删除失败，请重试' : '删除图片失败')
    previewRemovedIndices.add(previewViewerIndex.value)
    selectedAssets.value = new Set([...selectedAssets.value].filter(id => id !== asset.id))
    if (previewViewerIndex.value + 1 < assetTotal.value) void stepPreviewViewer(1).catch(() => { ElMessage.warning('下一张预览加载失败，请手动切换') })
    else closePreviewViewer()
    ElMessage.success(ignore ? '已删除并加入忽略清单' : '已移到待整理区已删除列表')
    void reloadVisibleAssets()
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.message || error?.message || '操作失败，请重试')
  } finally { previewViewerAction.value = '' }
}
async function stepPreviewViewer(direction: -1 | 1) {
  if (!previewViewerVisible.value) return
  let targetIndex = previewViewerIndex.value + direction
  while (targetIndex >= 0 && targetIndex < assetTotal.value) {
    const cached = previewViewerPages[Math.floor(targetIndex / assetPageSize.value)]?.[targetIndex % assetPageSize.value]
    if (!cached || !previewSkippedUrls.has(cached.normalizedUrl)) break
    targetIndex += direction
  }
  if (targetIndex < 0 || targetIndex >= assetTotal.value) return
  const targetPage = Math.floor(targetIndex / assetPageSize.value)
  let pageAssets = previewViewerPages[targetPage]
  if (!pageAssets) {
    try {
      pageAssets = await ensurePreviewPage(targetPage)
    } catch {
      ElMessage.error('无法加载相邻页面的图片列表')
      return
    }
  }
  if (!previewViewerVisible.value) return
  const asset = pageAssets[targetIndex % assetPageSize.value]
  if (asset) void loadPreviewViewerAsset(asset, targetIndex)
}

function closePreviewViewer() {
  const wasVisible = previewViewerVisible.value
  previewSession++
  previewPageRequests.clear()
  previewViewerController?.abort()
  previewViewerVisible.value = false
  previewViewerRequest += 1
  previewViewerLoading.value = false
  previewViewerAsset.value = null
  revokePreviewViewerObjectUrl()
  if (wasVisible) void reloadVisibleAssets()
}

function handlePreviewViewerKeydown(event: KeyboardEvent) {
  if (taskGalleryJobId.value || !previewViewerVisible.value || event.defaultPrevented || event.isComposing
    || event.ctrlKey || event.metaKey || event.altKey || event.repeat) return
  const target = event.target
  if (target instanceof HTMLElement && (target.isContentEditable
    || target.closest('input, textarea, select, [role="textbox"], [role="combobox"], .el-message-box, .el-dialog'))) return
  if (document.querySelector('.el-overlay-message-box')) return
  const key = event.key.toLowerCase()
  if (['a', 's', 'd', 'f'].includes(key)) {
    const asset = previewViewerAsset.value
    if (!showCrawlerImages.value || activeTab.value !== 'review' || taskDrawerVisible.value
      || !asset || asset.status !== 'DOWNLOADED' || previewViewerLoading.value
      || previewViewerAction.value || busy.value || pendingImportAssetIds.value.has(asset.id)) return
    event.preventDefault()
    const action = key === 'a' ? importPreviewAsset : key === 's' ? skipPreviewAsset
      : () => deletePreviewAsset(key === 'f')
    void action().catch((error: any) => ElMessage.error(error?.response?.data?.message || error?.message || '操作失败，请重试'))
    return
  }
  if (event.key === 'ArrowLeft') {
    event.preventDefault()
    void stepPreviewViewer(-1)
  } else if (event.key === 'ArrowRight') {
    event.preventDefault()
    void stepPreviewViewer(1)
  } else if (event.key === 'Escape') closePreviewViewer()
}

onBeforeRouteLeave(() => {
  taskGalleryJobId.value = null
  taskDrawerVisible.value = false
  siteConfigurationVisible.value = false
  siteDialogVisible.value = false
  pageAssetsDialogVisible.value = false
  filteredImagesDialogVisible.value = false
  closePreviewViewer()
})

async function saveRule(showMessage = true) {
  if (!activeSiteId.value) {
    ElMessage.warning('请先保存网站基础配置')
    return null
  }
  if (!form.name || !form.detailSelector) {
    ElMessage.warning('请填写规则名称和图片页选择器')
    return null
  }
  form.siteId = activeSiteId.value
  const { data } = await crawlApi.saveRule({ ...form })
  Object.assign(form, data)
  await loadRules(data.id)
  if (showMessage) ElMessage.success('规则已保存')
  return data
}

async function testRule() {
  busy.value = 'preview'
  const siteSnapshot = { ...siteForm }
  const ruleSnapshot = { ...form }
  try {
    const { data } = await crawlApi.preview(ruleSnapshot, siteSnapshot)
    if (siteForm.id !== siteSnapshot.id || form.id !== ruleSnapshot.id
      || siteForm.inspectionProxyMode !== siteSnapshot.inspectionProxyMode
      || siteForm.inspectionProxyId !== siteSnapshot.inspectionProxyId) return
    Object.assign(form, data.rule)
    previewUrls.value = data.detailUrls
    previewImageUrls.value = data.imageUrls
    previewImageError.value = data.imagePreviewError || ''
    data.detailUrls.length ? ElMessage.success(`测试命中 ${data.detailUrls.length} 个图片页链接，首个图片页提取 ${data.imageUrls.length} 张图片`)
      : ElMessage.warning('当前页面没有命中图片页链接')
  } catch (error: any) { ElMessage.error(error?.response?.data?.message || error?.message || '规则测试失败') }
  finally { busy.value = '' }
}

function useRule(rule: CrawlRule) {
  Object.assign(form, rule)
  previewUrls.value = []
  previewImageUrls.value = []
  previewImageError.value = ''
}

function newRule() {
  Object.assign(form, {
    id: undefined, siteId: activeSiteId.value || 0, name: '', enabled: rules.value.length === 0,
    detailSelector: '', detailUrlIncludes: '', detailUrlExcludes: '', nextSelector: '',
    imageSelector: 'img', imageAttributes: 'data-original,data-src,srcset,src',
    imageUrlIncludes: '', imageUrlExcludes: '', detailNextSelector: '', maxPagesPerDetail: 20,
  })
  previewUrls.value = []
  previewImageUrls.value = []
  previewImageError.value = ''
}

async function selectSite(site: CrawlSite) {
  activeSiteId.value = site.id || null
  Object.assign(siteForm, site)
  await loadRules()
}

async function openSiteConfiguration(site: CrawlSite, tab: 'basic' | 'rules' | 'scans' | 'queues' = 'basic') {
  siteConfigurationTab.value = tab
  siteConfigurationLoading.value = true
  siteConfigurationVisible.value = true
  try {
    await selectSite(site)
  } catch (error: any) {
    siteConfigurationVisible.value = false
    ElMessage.error(error?.response?.data?.message || '加载网站配置失败')
  } finally {
    siteConfigurationLoading.value = false
  }
}

function selectRuleById(id: string) {
  const rule = rules.value.find(item => item.id === Number(id))
  if (rule) useRule(rule)
}



function resetCreateSiteForm() {
  Object.assign(createSiteForm, {
    discoveryUrls: '', inspectionProxyMode: 'DEFAULT', inspectionProxyId: null,
    id: undefined, name: '', startUrl: '', blockedHosts: '', maxListPages: 100,
    maxDetailPages: 1000, maxImages: 5000, maxFileBytes: 20 * 1024 * 1024,
    minRequestIntervalMillis: 1000, imageHostTimeoutThreshold: 3,
    scheduleEnabled: false, dailyScanTime: '03:00', lastScheduledScanDate: null,
  })
}

function applyT66yPreset() {
  Object.assign(createSiteForm, {
    name: 't66y 图片版',
    startUrl: 'https://t66y.com/thread0806.php?fid=16',
    discoveryUrls: 'https://t66y.com/thread0806.php?fid=16',
    blockedHosts: '',
    maxListPages: 100,
    maxDetailPages: 5000,
    maxImages: 10000,
    maxFileBytes: 20 * 1024 * 1024,
    minRequestIntervalMillis: 10000,
    scheduleEnabled: false,
    dailyScanTime: '03:00',
  })
}

function openNewSiteDialog() {
  resetCreateSiteForm()
  siteDialogVisible.value = true
}

async function saveSite() {
  if (!siteForm.name || !siteForm.startUrl) {
    ElMessage.warning('请填写网站名称和起始 URL')
    return
  }
  try {
    const { data } = await crawlApi.saveSite({ ...siteForm })
    Object.assign(siteForm, data)
    activeSiteId.value = data.id || null
    await loadSites()
    await loadRules()
    ElMessage.success('网站基础配置已保存')
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.message || '网站配置保存失败')
  }
}

async function createSite() {
  if (!createSiteForm.name || !createSiteForm.startUrl) {
    ElMessage.warning('请填写网站名称和起始 URL')
    return
  }
  siteSaveBusy.value = true
  try {
    const { data } = await crawlApi.saveSite({ ...createSiteForm })
    siteDialogVisible.value = false
    await loadSites()
    const createdSite = sites.value.find(site => site.id === data.id) || data
    await selectSite(createdSite)
    if (data.startUrl === 'https://t66y.com/thread0806.php?fid=16') {
      Object.assign(form, {
        id: undefined,
        siteId: data.id,
        name: 't66y 图片帖子',
        enabled: true,
        detailSelector: "#tbody h3 a[href^='/htm_data/'][href$='.html']",
        detailUrlIncludes: '/16/',
        detailUrlExcludes: '',
        nextSelector: ".pages a[href^='thread0806.php']:matchesOwn(^下一頁$)",
        imageSelector: '#conttpc img',
        imageAttributes: 'ess-data,src,data-original,data-src,srcset',
        imageUrlIncludes: '/i/',
        imageUrlExcludes: 'thumb,avatar,adblo_ck',
        detailNextSelector: '',
        maxPagesPerDetail: 1,
      })
      const rule = await saveRule(false)
      if (rule) useRule(rule)
    }
    siteConfigurationTab.value = 'rules'
    siteConfigurationVisible.value = true
    ElMessage.success('网站已创建')
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.message || '网站创建失败')
  } finally {
    siteSaveBusy.value = false
  }
}

async function activateRule(rule: CrawlRule) {
  const { data } = await crawlApi.saveRule({ ...rule, enabled: true })
  await loadRules(data.id)
  useRule(data)
  ElMessage.success(`“${data.name}”已设为当前生效规则`)
}

async function controlJob(action: 'pause' | 'resume' | 'cancel') {
  if (!activeJob.value) return
  if (action === 'pause') await crawlApi.pause(activeJob.value.id)
  else if (action === 'resume') await crawlApi.resume(activeJob.value.id)
  else await crawlApi.cancel(activeJob.value.id)
  await loadJobs(); await loadJobDetail()
}

async function togglePageIncluded(page: CrawlPage, included: boolean) {
  if (!activeJobId.value) return
  const { data } = await crawlApi.selectPages(activeJobId.value, [page.id], included)
  page.included = included
  includedPageTotal.value = data.included
}

function onPageIncludedChange(page: CrawlPage, value: string | number | boolean) {
  void togglePageIncluded(page, Boolean(value))
}

async function setCurrentPagesIncluded(included: boolean) {
  if (!activeJobId.value || !pages.value.length) return
  const ids = pages.value.filter(page => page.included !== included).map(page => page.id)
  if (!ids.length) return
  const { data } = await crawlApi.selectPages(activeJobId.value, ids, included)
  pages.value.forEach(page => { page.included = included })
  includedPageTotal.value = data.included
}

function searchPages() {
  pagePage.value = 0
  void loadJobDetail()
}

function changePageListPage(page: number) {
  pagePage.value = page - 1
  void loadJobDetail()
}

function toggleAsset(id: number) {
  if (pendingImportAssetIds.value.has(id)) return
  const next = new Set(selectedAssets.value)
  next.has(id) ? next.delete(id) : next.add(id)
  selectedAssets.value = next
}

function taskAssetImported(asset: CrawlAsset) {
  return asset.status === 'IMPORTED' || asset.importedPhotoId != null
}

function taskAssetSelectable(asset: CrawlAsset) {
  return asset.status === 'DOWNLOADED' && !taskAssetImported(asset) && !pendingImportAssetIds.value.has(asset.id)
}

function selectTaskPageAssets() {
  selectedAssets.value = new Set(taskImageAssets.value.filter(taskAssetSelectable).map(asset => asset.id))
}

async function importTaskSelected() {
  const ids = taskImageAssets.value.filter(asset => selectedAssets.value.has(asset.id) && taskAssetSelectable(asset)).map(asset => asset.id)
  if (!ids.length || busy.value) return
  await importSelected(ids)
}

function selectedAssetGroups(assetIds: Set<number> = selectedAssets.value) {
  const groups = new Map<number, number[]>()
  for (const asset of assets.value) {
    if (!assetIds.has(asset.id)) continue
    const ids = groups.get(asset.jobId) || []
    ids.push(asset.id)
    groups.set(asset.jobId, ids)
  }
  return [...groups].map(([jobId, ids]) => ({ jobId, ids }))
}

function selectAllDownloadable() {
  selectedAssets.value = new Set(reviewAssets.value.filter(asset => asset.status === 'DOWNLOADED' && !pendingImportAssetIds.value.has(asset.id)).map(asset => asset.id))
}

function toggleAllDownloadable(selected: string | number | boolean) {
  if (Boolean(selected)) selectAllDownloadable()
  else selectedAssets.value = new Set()
}

async function deleteDownloadedFiles() {
  if (!activeJob.value || busy.value) return
  try {
    await ElMessageBox.confirm('将永久删除本任务所有已下载原图和缩略图（包含已删除列表中的文件），无法恢复。任务记录和已导入图库的照片保留。是否继续？', '删除所有已下载图片', { type: 'warning', confirmButtonText: '永久删除', cancelButtonText: '取消' })
  } catch { return }
  busy.value = 'delete-downloads'
  try {
    const { data } = await crawlApi.deleteDownloadedFiles(activeJob.value.id)
    if (data.failed) ElMessage.warning(`已删除 ${data.success} 张，${data.failed} 张失败，请重试`)
    else ElMessage.success(`已永久删除 ${data.success} 张采集图片文件`)
    selectedAssets.value = new Set()
    await loadJobDetail()
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.message || '删除图片失败，请重试')
  } finally { busy.value = '' }
}

async function deleteSelected() {
  const groups = selectedAssetGroups()
  if (!groups.length) return
  const results = await Promise.all(groups.map(group => crawlApi.deleteAssets(group.jobId, group.ids)))
  const changed = results.reduce((total, result) => total + result.data.success, 0)
  ElMessage.success(`已移到待整理区已删除列表：${changed} 张`)
  selectedAssets.value = new Set()
  await reloadVisibleAssets()
}

async function skipSelectedNextTime(assetIds?: number[]) {
  const ids = new Set(assetIds ?? selectedAssets.value)
  const preview = assetIds && previewViewerVisible.value ? previewViewerAsset.value : null
  const groups = preview && ids.has(preview.id) ? [{ jobId: preview.jobId, ids: [preview.id] }] : selectedAssetGroups(ids)
  if (!groups.length) return
  let reason = '重复图片'
  try {
    const { value } = await ElMessageBox.prompt(
      '这些图片将从待整理区隐藏，以后遇到相同图片 URL 不再下载；当前本地文件保留。',
      '以后不再采集',
      { inputValue: '重复图片', confirmButtonText: '加入跳过清单', cancelButtonText: '取消', modalClass: assetIds ? 'collection-preview-message-box' : '' },
    )
    reason = value
  } catch { return }
  try {
    if (preview) {
      await Promise.all([...previewPageRequests.values()])
      if (previewViewerIndex.value + 1 < assetTotal.value) await ensurePreviewPage(Math.floor((previewViewerIndex.value + 1) / assetPageSize.value))
    }
    const results = await Promise.all(groups.map(group => crawlApi.skipAssets(group.jobId, group.ids, reason)))
    const skipped = results.reduce((total, result) => total + result.data.success, 0)
    if (preview && skipped) {
      previewSkippedUrls.add(preview.normalizedUrl)
      previewRemovedIndices.add(previewViewerIndex.value)
      if (previewViewerIndex.value + 1 < assetTotal.value) await stepPreviewViewer(1)
      else closePreviewViewer()
    }
    ElMessage.success(`已加入跳过清单：${skipped} 张`)
    selectedAssets.value = new Set([...selectedAssets.value].filter(id => !ids.has(id)))
    await loadImageSkips()
    await reloadVisibleAssets()
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.message || '加入跳过清单失败')
  }
}

async function viewPageAssets(page: CrawlPage) {
  selectedSourcePage.value = page
  pageAssetsPage.value = 0
  pageAssets.value = []
  pageAssetsTotal.value = 0
  pageAssetsDialogVisible.value = true
  await loadPageAssets()
}

async function loadPageAssets() {
  if (!activeJobId.value || !selectedSourcePage.value) return
  const { data } = await crawlApi.assets(
    activeJobId.value, pageAssetsPage.value, 48, '', false, false, selectedSourcePage.value.id)
  pageAssets.value = data.content
  pageAssetsTotal.value = data.totalElements
  if (!showCrawlerImages.value) return
  await Promise.all(pageAssets.value
    .filter(asset => !['PENDING', 'RUNNING', 'FAILED', 'SKIPPED', 'DELETED'].includes(asset.status) && !previewImages[asset.id])
    .map(asset => thumbnailQueue.enqueue(asset.id)))
}

function changePageAssetsPage(page: number) {
  pageAssetsPage.value = page - 1
  void loadPageAssets()
}

function searchImageSkips() {
  skipPage.value = 0
  void loadImageSkips()
}

function changeSkipPage(page: number) {
  skipPage.value = page - 1
  void loadImageSkips()
}

async function removeImageSkip(skip: CrawlImageSkip) {
  try {
    await ElMessageBox.confirm('移除后，未来再次遇到这个图片 URL 时会恢复下载。', '移除跳过规则')
  } catch { return }
  await crawlApi.deleteImageSkip(skip.id)
  ElMessage.success('已移除跳过规则')
  await loadImageSkips()
}

async function editSelected() {
  const groups = selectedAssetGroups()
  if (!groups.length) return
  const results = await Promise.all(groups.map(group => crawlApi.editAssets(group.jobId, group.ids, batchNote.value)))
  const updated = results.reduce((total, result) => total + result.data.success, 0)
  ElMessage.success(`已更新 ${updated} 张图片的备注`)
  await reloadVisibleAssets()
}

async function restoreDeleted(asset: CrawlAsset) {
  await crawlApi.restoreAssets(asset.jobId, [asset.id])
  await reloadVisibleAssets()
}

async function analyzeSimilarity() {
  if (!reviewJobs.value.length) return
  busy.value = 'similarity'
  try {
    const results = await Promise.all(reviewJobs.value.map(job =>
      crawlApi.analyzeSimilarity(job.id, similarityThreshold.value)))
    const data = results.reduce((total, result) => ({
      analyzed: total.analyzed + result.data.analyzed,
      groups: total.groups + result.data.groups,
      matched: total.matched + result.data.matched,
    }), { analyzed: 0, groups: 0, matched: 0 })
    similarOnly.value = data.groups > 0
    exactDuplicateOnly.value = false
    assetStatus.value = ''
    assetPage.value = 0
    await loadReviewData()
    if (data.groups) ElMessage.success(`已分析 ${data.analyzed} 张，找到 ${data.groups} 组、共 ${data.matched} 张相似图片`)
    else ElMessage.info(`已分析 ${data.analyzed} 张，没有发现相似图片`)
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.message || '相似图片分析失败')
  } finally { busy.value = '' }
}

async function importSelected(assetIds?: number[], previewAsset?: CrawlAsset) {
  const groups = previewAsset ? [{ jobId: previewAsset.jobId, ids: [previewAsset.id] }] : selectedAssetGroups(assetIds ? new Set(assetIds) : selectedAssets.value)
  if (!groups.length) return
  if (!assetIds) {
    const previews = await Promise.all(groups.map(async group => ({
      ...group, preview: (await crawlApi.importPreview(group.jobId, group.ids)).data,
    })))
    const preview = previews.reduce((total, item) => ({
      importable: total.importable + item.preview.importable,
      duplicates: total.duplicates + item.preview.duplicates,
      alreadyImported: total.alreadyImported + item.preview.alreadyImported,
      blocked: total.blocked + item.preview.blocked,
    }), { importable: 0, duplicates: 0, alreadyImported: 0, blocked: 0 })
    const summary = `预计新增 ${preview.importable} 张，图库重复 ${preview.duplicates} 张，已入库 ${preview.alreadyImported} 张，当前不可入库 ${preview.blocked} 张。继续后将逐项处理并启动新增图片的 AI 索引。`
    try { await ElMessageBox.confirm(summary, '入库预检', { type: preview.blocked ? 'warning' : 'info' }) }
    catch { return }
  }
  busy.value = 'import'
  const submittedIds = new Set(groups.flatMap(group => group.ids))
  pendingImportAssetIds.value = new Set([...pendingImportAssetIds.value, ...submittedIds])
  selectedAssets.value = new Set([...selectedAssets.value].filter(id => !submittedIds.has(id)))
  const batchIds: number[] = []
  const batchAssets = new Map<number, number[]>()
  const acceptedAssetIds = new Set<number>()
  try {
    for (const group of groups) {
      const signature = JSON.stringify({
        jobId: group.jobId,
        ids: [...group.ids].sort((a, b) => a - b),
        albumId: targetAlbumId.value,
        tagIds: [...targetTagIds.value].sort((a, b) => a - b),
      })
      if (pendingImport.value?.signature !== signature) pendingImport.value = { signature, key: newImportKey() }
      const { data } = await crawlApi.importAssets(
        group.jobId, group.ids, targetAlbumId.value, targetTagIds.value, pendingImport.value.key)
      batchIds.push(data.batchId)
      batchAssets.set(data.batchId, group.ids)
      group.ids.forEach(id => acceptedAssetIds.add(id))
      recentImportProgressCount.value = 0
      void loadImportBatch(data.batchId, '').catch(() => { ElMessage.warning('入库已提交，进度获取失败，稍后自动重试') })
    }
    pendingImport.value = null
    if (assetIds && previewViewerVisible.value && previewViewerAsset.value && acceptedAssetIds.has(previewViewerAsset.value.id)) {
      void stepPreviewViewer(1).catch(() => { ElMessage.warning('下一张预览加载失败，请手动切换') })
    }
    selectedAssets.value = new Set([...selectedAssets.value].filter(id => !acceptedAssetIds.has(id)))
    void monitorImportBatches(batchIds, batchAssets)
    ElMessage.info('图片已提交后台入库，批次进度会显示在下方；完成后会自动刷新图库和待整理列表')
  } catch (error: any) {
    selectedAssets.value = new Set([...selectedAssets.value].filter(id => !acceptedAssetIds.has(id)))
    if (batchIds.length) void monitorImportBatches(batchIds, batchAssets)
    ElMessage.error(error?.response?.data?.message || error?.message || '入库请求失败，可直接重试，已完成项目不会重复入库')
  } finally {
    pendingImportAssetIds.value = new Set([...pendingImportAssetIds.value]
      .filter(id => !submittedIds.has(id) || acceptedAssetIds.has(id)))
    busy.value = ''
    void reloadVisibleAssets()
  }
}

function newImportKey() {
  return globalThis.crypto?.randomUUID?.() || `${Date.now()}-${Math.random().toString(36).slice(2)}`
}

async function loadImportBatch(batchId: number, status = importItemStatus.value) {
  const [batchResult, itemResult] = await Promise.all([
    crawlApi.importBatch(batchId, importPolling.signal),
    crawlApi.importItems(batchId, 0, 100, status, importPolling.signal),
  ])
  recentImportBatch.value = batchResult.data
  recentImportItems.value = itemResult.data.content
  importItemStatus.value = status
  return batchResult.data
}

async function monitorImportBatches(batchIds: number[], batchAssets: Map<number, number[]>) {
  const pending = new Set(batchIds)
  const totals = { success: 0, skipped: 0, fail: 0 }
  let interval = 10000
  while (pending.size && !importPolling.signal.aborted) {
    await new Promise(resolve => setTimeout(resolve, interval))
    interval = Math.min(interval * 2, 30000)
    for (const batchId of pending) {
      if (importPolling.signal.aborted) return
      try {
        const { data } = await crawlApi.importBatch(batchId, importPolling.signal)
        if (recentImportBatch.value?.id === batchId || batchId === batchIds[batchIds.length - 1]) recentImportBatch.value = data
        if (batchId === batchIds[batchIds.length - 1] && data.status === 'RUNNING' && importBatchVisible.value) {
          const { data: itemPage } = await crawlApi.importItems(batchId, 0, 200, '', importPolling.signal)
          recentImportProgressCount.value = itemPage.content.filter(item => ['SUCCESS', 'SKIPPED', 'FAILED'].includes(item.status)).length
          if (!importItemStatus.value) recentImportItems.value = itemPage.content
        }
        if (!['COMPLETED', 'PARTIAL', 'FAILED'].includes(data.status)) continue
        if (recentImportBatch.value?.id === batchId) {
          try { await loadImportBatch(batchId, data.fail ? 'FAILED' : importItemStatus.value) }
          catch { /* The batch is complete; a later refresh can load its item details. */ }
        }
        pending.delete(batchId)
        totals.success += data.success
        totals.skipped += data.skipped
        totals.fail += data.fail
        const completedIds = new Set(batchAssets.get(batchId) || [])
        pendingImportAssetIds.value = new Set([...pendingImportAssetIds.value].filter(id => !completedIds.has(id)))
      } catch { /* Retry transient status polling failures. */ }
    }
  }
  if (importPolling.signal.aborted) return
  window.dispatchEvent(new Event('photos-changed'))
  if (totals.fail) ElMessage.warning(`入库批次已结束：成功 ${totals.success}，重复跳过 ${totals.skipped}，失败 ${totals.fail}`)
  else ElMessage.success(`入库批次已结束：成功 ${totals.success}，重复跳过 ${totals.skipped}`)
  if (activeTab.value === 'review' && !taskDrawerVisible.value) await loadReviewData()
}

function filterImportItems(status: string) {
  if (!recentImportBatch.value) return
  void loadImportBatch(recentImportBatch.value.id, status)
}

const purgeProgress = ref('')
async function purgeSelectedTasks() {
  if (purgeProgress.value || batchPrioritySaving.value || prioritySaving.value.size) return
  const ids = planTaskPurge(filteredJobs.value, selectedTaskIds.value)
  const skipped = selectedTaskIds.value.length - ids.length
  if (!ids.length) {
    ElMessage.warning('所选任务已不符合筛选条件，请重新选择')
    return
  }
  const hint = skipped ? `将跳过 ${skipped} 个已不符合筛选条件的任务。` : ''
  try {
    await ElMessageBox.confirm(
      `${hint}运行中和等待中的任务会先取消。将永久删除 ${ids.length} 个任务及其链接清单和待整理文件，无法恢复。已入库的图库照片会保留。`,
      '批量删除任务',
      { type: 'warning', confirmButtonText: `永久删除 ${ids.length} 个任务`, cancelButtonText: '取消' },
    )
  } catch { return }

  const updateProgress = (count: number) => { purgeProgress.value = `正在删除任务 ${count}/${ids.length}` }
  updateProgress(0)
  try {
    const deleted = await purgeTasks(ids, crawlApi.purgeJob, updateProgress)
    const retained = (job: CrawlJob) => !deleted.has(job.id)
    jobs.value = jobs.value.filter(retained)
    if (taskPageNameResults.value) taskPageNameResults.value = taskPageNameResults.value.filter(retained)
    selectedTaskIds.value = selectedTaskIds.value.filter(id => !deleted.has(id))
    if (activeJobId.value != null && deleted.has(activeJobId.value)) {
      taskDrawerVisible.value = false
      activeJobId.value = null
      pages.value = []
      assets.value = []
    }
    const failed = ids.length - deleted.size
    const summary = `已删除 ${deleted.size} 个任务${skipped ? `，跳过 ${skipped} 个` : ''}`
    if (failed) ElMessage.warning(`${summary}，${failed} 个未确认删除，请检查后重试`)
    else ElMessage.success(summary)
    try { await loadJobs() }
    catch { ElMessage.warning('任务列表刷新失败，请手动刷新') }
    taskPage.value = Math.min(taskPage.value, Math.max(1, Math.ceil(filteredJobs.value.length / taskPageSize.value)))
  } finally {
    purgeProgress.value = ''
  }
}

async function purgeJob() {
  if (!activeJob.value) return
  try { await ElMessageBox.confirm('运行中和等待中的任务会先取消。将永久删除这个采集任务、链接清单和待整理文件。已入库的图库照片不会删除。', '清理采集任务', { type: 'error' }) }
  catch { return }
  const id = activeJob.value.id
  let data
  try {
    data = (await crawlApi.purgeJob(id)).data
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.message || '删除失败，请刷新后重试')
    return
  }
  if (data.fileFail) {
    ElMessage.warning(`${data.fileFail} 个本地文件清理失败，任务记录已保留，可稍后重试`)
    return
  }
  ElMessage.success('采集任务已清理')
  selectTask(id, false)
  taskDrawerVisible.value = false
  activeJobId.value = null
  pages.value = []
  assets.value = []
  await loadJobs()
  await loadJobDetail()
}

function formatBytes(size?: number) {
  if (!size) return '—'
  return size < 1024 * 1024 ? `${Math.round(size / 1024)} KB` : `${(size / 1024 / 1024).toFixed(1)} MB`
}

function imageTypeLabel(asset: CrawlAsset | null) {
  if (!asset) return '图片'
  const mimeSubtype = asset.contentType?.split('/').pop()?.split(';')[0]?.trim()
  let imagePath = ''
  try { imagePath = new URL(asset.imageUrl).pathname } catch { /* use the original filename fallback */ }
  const extension = asset.originalFilename?.match(/\.([a-z0-9]{2,5})$/i)?.[1]
    || imagePath.match(/\.([a-z0-9]{2,5})$/i)?.[1]
  const type = (mimeSubtype || extension || '').toLowerCase()
  const labels: Record<string, string> = { jpeg: 'JPG', jpg: 'JPG', 'svg+xml': 'SVG', 'x-icon': 'ICO' }
  return labels[type] || type.toUpperCase() || '图片'
}

watch(activeJobId, () => { if (activeTab.value === 'review' && !taskDrawerVisible.value) return; scanResultPage.value = 0; scanResults.value = { content: [], totalElements: 0, newCount: 0, duplicateCount: 0 }; imageProgress.value = { total: 0, processed: 0, downloaded: 0, runningAsset: null, currentProxyName: null }; assetPage.value = 0; pagePage.value = 0; pageQuery.value = ''; selectedAssets.value = new Set(); void loadJobDetail() })
watch(taskAssetView, value => {
  if (taskAssetViewCacheKey) {
    try { localStorage.setItem(taskAssetViewCacheKey, value) } catch { /* View preference remains active for this page. */ }
  }
})
watch(filteredJobs, rows => {
  if (selectedTaskIds.value.length && !purgeProgress.value) {
    selectedTaskIds.value = planTaskPurge(rows, selectedTaskIds.value)
  }
})
watch([taskKind, taskSiteId, taskStatus, taskPageNameApplied], () => {
  selectedTaskIds.value = []
})
watch([taskKind, taskSiteId, taskStatus], () => { taskPage.value = 1 })
watch(activeTab, tab => {
  thumbnailQueue.cancel()
  missingThumbnails.clear()
  if (tab === 'skips') void loadImageSkips()
  else { skipRequest++; skipThumbnailController?.abort(); clearSkipThumbnails() }
  if (tab === 'statistics') {
    if (statisticsVisited.value) void statisticsPanel.value?.refresh()
    else statisticsVisited.value = true
  }
  if (tab === 'review') {
    detailRequest++
    void loadReviewData()
  } else {
    reviewRequest++
    reviewController?.abort()
    if (tab === 'tasks' && !activeJobId.value && jobs.value.length) activeJobId.value = jobs.value[0].id
  }
})
watch(taskDrawerVisible, () => {
  thumbnailQueue.cancel()
  assetPage.value = 0
  if (activeTab.value === 'review' && !taskDrawerVisible.value) void loadReviewData()
  else {
    if (taskDrawerVisible.value) { reviewRequest++; reviewController?.abort() }
    void loadJobDetail()
  }
})
watch([taskDrawerVisible, activeJobId], () => {
  if (taskDrawerVisible.value) {
    taskDetailTab.value = activeJob.value && ['DOWNLOAD', 'REVIEW'].includes(activeJob.value.phase) ? 'images' : 'scan-results'
  }
})
watch([assetStatus, reviewImportStatus, reviewSourcePageId], () => { assetPage.value = 0; selectedAssets.value = new Set(); void reloadVisibleAssets() })
watch(exactDuplicateOnly, value => { if (value) similarOnly.value = false; assetPage.value = 0; selectedAssets.value = new Set(); void reloadVisibleAssets() })
watch(similarOnly, value => { if (value) exactDuplicateOnly.value = false; assetPage.value = 0; selectedAssets.value = new Set(); void reloadVisibleAssets() })

function changeAssetPage(page: number) {
  thumbnailQueue.cancel()
  assetPage.value = page - 1
  selectedAssets.value = new Set()
  void reloadVisibleAssets()
}
let crawlerUnmounted = false
function startAutoRefresh() {
  if (pollTimer) clearInterval(pollTimer)
  if (crawlerUnmounted) return
  pollTimer = setInterval(async () => {
    if (polling) return
    polling = true
    try {
      if (previewViewerVisible.value || purgeProgress.value) return
      if (activeTab.value === 'review' && !taskDrawerVisible.value) {
        if (!reviewController) await loadReviewData()
      } else {
        await loadJobs()
        if (taskDrawerVisible.value) await loadJobDetail()
      }
    } catch { /* A transient polling failure is retried on the next interval. */ }
    finally { polling = false }
  }, autoRefreshInterval.value)
}
watch(autoRefreshInterval, value => {
  if (autoRefreshCacheKey) {
    try { localStorage.setItem(autoRefreshCacheKey, String(value)) } catch { /* Keep the preference in memory. */ }
  }
  startAutoRefresh()
})
onMounted(async () => {
  const [,, albumResult, tagResult] = await Promise.all([loadSites(), loadJobs(), albumApi.list(), tagApi.list()])
  await loadInspectionProxies()
  albums.value = albumResult.data
  tags.value = tagResult.data
  startAutoRefresh()
  window.addEventListener('keydown', handlePreviewViewerKeydown)
})
onUnmounted(() => {
  reviewRequest++
  reviewController?.abort()
  skipRequest++
  skipThumbnailController?.abort()
  clearSkipThumbnails()
  importPolling.abort()
  reviewThumbnailObserver?.disconnect()
  thumbnailQueue.dispose()
  crawlerUnmounted = true
  if (pollTimer) clearInterval(pollTimer)
  if (downloadClockTimer) clearInterval(downloadClockTimer)
  window.removeEventListener('keydown', handlePreviewViewerKeydown)
  previewViewerRequest += 1
  revokePreviewViewerObjectUrl()
  Object.values(previewImages).forEach(URL.revokeObjectURL)
})
</script>

<template>
  <main class="crawler-page crawler-controls">
    <el-card class="hero-card surface-card" shadow="never">
      <div class="crawler-hero">
        <div class="hero-copy">
          <span class="hero-symbol"><el-icon><MagicStick /></el-icon></span>
          <div><p class="eyebrow">PRIVATE COLLECTION AUTOMATION</p><h1>图片采集中心</h1><p class="subtitle">扫描发现页面，按需采集图片，整理珍藏。</p></div>
        </div>
        <el-space wrap>
          <el-tag v-if="activeJobs.length" type="primary" effect="light" round>{{ activeJobs.length }} 个任务运行中</el-tag>
          <el-tag v-else type="success" effect="light" round><el-icon><CircleCheck /></el-icon>&nbsp;系统空闲</el-tag>
          <span>自动刷新</span>
          <el-select v-model="autoRefreshInterval" aria-label="自动刷新时间间隔" style="width: 110px">
            <el-option v-for="option in autoRefreshOptions" :key="option.value" :label="option.label" :value="option.value" />
          </el-select>
          <el-button :icon="Refresh" circle aria-label="刷新采集数据" @click="refresh" />
          <el-button :icon="Delete" :loading="importedCopiesCleaning" round title="清理当前账户已入库图片的采集原图及缩略图，图库文件保留" @click="cleanupImportedCopies">一键清理已入库副本</el-button>
          <el-button :icon="Plus" round @click="activeTab = 'sites'; openNewSiteDialog()">新增网站</el-button>
          <el-button type="primary" :icon="Plus" round @click="openNewCollection">新建采集任务</el-button>
        </el-space>
      </div>
    </el-card>

    <CrawlDiskGuardPanel />

    <el-dialog v-model="newCollectionVisible" title="新建采集任务" width="min(520px, 94vw)" :close-on-click-modal="!newCollectionSaving" :close-on-press-escape="!newCollectionSaving" :show-close="!newCollectionSaving">
      <el-form label-position="top" @submit.prevent="createCollection">
        <el-form-item label="采集网站" required><el-select v-model="newCollectionSiteId" placeholder="选择已配置的网站" filterable aria-label="采集网站" style="width: 100%"><el-option v-for="site in sites" :key="site.id" :label="site.name" :value="site.id" /></el-select></el-form-item>
        <el-form-item label="网页地址" required><el-input v-model="newCollectionUrl" placeholder="https://example.com/photos/123" :maxlength="2048" clearable aria-label="要采集的网页地址" /></el-form-item>
        <p>使用所选网站当前生效的规则解析该页面，创建后自动进入采集队列。</p>
        <el-alert v-if="!sites.length" title="请先新增网站并配置生效的解析规则" type="info" :closable="false" />
      </el-form>
      <template #footer><el-button :disabled="newCollectionSaving" @click="newCollectionVisible = false">取消</el-button><el-button type="primary" :loading="newCollectionSaving" :disabled="!sites.length" @click="createCollection">创建采集任务</el-button></template>
    </el-dialog>

    <div class="workspace-switcher surface-card">
      <el-segmented v-model="activeTab" :options="tabOptions" block aria-label="图片采集中心栏目" />
    </div>

    <CrawlStatisticsPanel v-if="statisticsVisited" v-show="activeTab === 'statistics'" ref="statisticsPanel" />

    <section v-if="activeTab === 'overview'" class="overview-workspace" role="tabpanel">
      <div class="metric-grid">
        <el-card v-for="metric in metrics" :key="metric.label" class="metric-card surface-card" shadow="never">
          <div class="metric-top"><span class="metric-icon"><el-icon><component :is="metric.icon" /></el-icon></span><el-statistic :value="metric.value" /></div>
          <strong>{{ metric.label }}</strong><p>{{ metric.note }}</p>
        </el-card>
      </div>

      <div class="overview-grid">
        <el-card class="pipeline-card surface-card" shadow="never">
          <template #header><div class="card-heading"><div><p class="eyebrow">WORKFLOW</p><h2>采集流程</h2><p>扫描页发现新链接，网站队列负责并发采集。</p></div><el-tag type="info" effect="plain" round>4 个阶段</el-tag></div></template>
          <el-steps :active="activeJobs.length ? 1 : 0" align-center finish-status="success">
            <el-step title="发现链接" description="扫描列表页" :icon="Search" />
            <el-step title="待采集页" description="按 URL 创建任务" :icon="CircleCheck" />
            <el-step title="下载校验" description="域名与大小限制" :icon="Download" />
            <el-step title="整理入库" description="去重与标注" :icon="Collection" />
          </el-steps>
        </el-card>

        <el-card class="quick-card surface-card" shadow="never">
          <template #header><div class="card-heading"><div><p class="eyebrow">QUICK START</p><h2>快速开始</h2></div></div></template>
          <el-timeline>
            <el-timeline-item type="primary" hollow><strong>添加采集网站</strong><p>配置网站入口与域名黑名单</p></el-timeline-item>
            <el-timeline-item type="primary" hollow><strong>配置解析规则</strong><p>选择图片页链接与原图节点</p></el-timeline-item>
            <el-timeline-item type="success" hollow><strong>启动扫描</strong><p>扫描结果进入待采集页，按需发起采集</p></el-timeline-item>
          </el-timeline>
          <el-button type="primary" :icon="Plus" round @click="activeTab = 'sites'; openNewSiteDialog()">{{ sites.length ? '添加采集网站' : '配置第一个网站' }}</el-button>
        </el-card>
      </div>

      <el-card class="recent-card surface-card" shadow="never">
        <template #header><div class="card-heading"><div><p class="eyebrow">RECENT ACTIVITY</p><h2>最近任务</h2></div><el-button link type="primary" :icon="Refresh" @click="refresh">刷新</el-button></div></template>
        <el-table v-if="recentJobs.length" :data="recentJobs" table-layout="fixed">
          <el-table-column label="任务" min-width="230"><template #default="{ row }"><div class="task-name"><strong>{{ row.name }}</strong><p>{{ phaseLabel(row.phase) }} · {{ formatTime(row.createdAt) }}</p></div></template></el-table-column>
          <el-table-column label="进度" min-width="190"><template #default="{ row }"><el-progress :percentage="jobProgress(row)" :stroke-width="7" /></template></el-table-column>
          <el-table-column label="已下载" prop="imagesDownloaded" width="100" align="center" />
          <el-table-column label="状态" width="120"><template #default="{ row }"><el-tag :type="statusType(row.status)" effect="light" round>{{ statusLabel(row.status) }}</el-tag></template></el-table-column>
          <el-table-column label="" width="100" align="right"><template #default="{ row }"><el-button link type="primary" @click="openJob(row, row.phase === 'REVIEW' ? 'review' : 'tasks')">查看</el-button></template></el-table-column>
        </el-table>
        <el-empty v-else description="暂无采集任务"><el-button type="primary" link @click="activeTab = 'sites'">前往配置网站</el-button></el-empty>
      </el-card>
    </section>

    <section v-else-if="activeTab === 'sites'" class="site-catalog surface-card" role="tabpanel">
      <div class="card-heading"><div><p class="eyebrow">SOURCES</p><h2>采集网站</h2><p>按网站管理采集入口、访问配置与解析规则。</p></div><el-button type="primary" :icon="Plus" round @click="openNewSiteDialog">新增网站</el-button></div>
      <div v-if="sites.length" class="site-grid">
        <article v-for="site in sites" :key="site.id" class="site-card">
          <div class="site-top">
            <span class="source-avatar">{{ site.name.slice(0, 1) }}</span>
            <div class="site-identity"><h3><button type="button" class="site-name-button" @click="openSiteConfiguration(site)">{{ site.name }}</button></h3><a :href="site.startUrl" target="_blank" rel="noopener noreferrer">{{ site.startUrl }}</a></div>
            <el-tag type="info" size="small" round>独立扫描页</el-tag>
          </div>
          <div class="site-stats"><span><b>{{ site.maxListPages }}</b> 列表页</span><span><b>{{ site.maxDetailPages }}</b> 图片页</span><span><b>{{ site.maxImages }}</b> 张图片</span></div>
          <p class="site-health-line">请求间隔 {{ site.minRequestIntervalMillis }} ms · 在扫描页中配置自动扫描周期</p>
          <footer><el-button type="primary" plain :icon="Search" @click="openSiteConfiguration(site, 'scans')">扫描页管理</el-button><el-button :icon="Setting" @click="openSiteConfiguration(site)">网站设置</el-button><el-button :icon="EditPen" @click="openSiteConfiguration(site, 'rules')">解析规则</el-button></footer>
        </article>
      </div>
      <el-empty v-else description="尚未配置采集网站"><el-button type="primary" :icon="Plus" @click="openNewSiteDialog">新增网站</el-button></el-empty>
    </section>

    <CrawlWorkflowPanel :refresh-interval="autoRefreshInterval" v-else-if="activeTab === 'pages'" mode="pages" :sites="sites" :jobs="jobs" @open-job="openWorkflowJob" @changed="loadJobs" />
    <CrawlWorkflowPanel :refresh-interval="autoRefreshInterval" v-else-if="activeTab === 'collected-pages'" mode="collected-pages" :sites="sites" :jobs="jobs" @open-job="openWorkflowJob" @changed="loadJobs" />

    <section v-else-if="activeTab === 'tasks'" class="surface-card task-list-panel" role="tabpanel"
      v-loading="!!purgeProgress" :element-loading-text="purgeProgress" :inert="!!purgeProgress">
      <div class="card-heading"><div><p class="eyebrow">TASKS</p><h2>扫描与采集任务</h2><p>点击任务，查看实时进度、页面和采集结果。</p></div><el-button :icon="Refresh" circle aria-label="刷新任务" @click="refresh" /></div>
      <el-space wrap class="task-list-filters"><el-select v-model="taskKind" placeholder="任务类型"><el-option label="全部任务" value="" /><el-option label="扫描任务" value="scan" /><el-option label="采集任务" value="collect" /></el-select><el-select v-model="taskSiteId" clearable placeholder="全部网站"><el-option v-for="site in sites" :key="site.id" :value="site.id!" :label="site.name" /></el-select><el-select v-model="taskStatus" placeholder="任务状态"><el-option label="全部状态" value="" /><el-option label="等待中" value="QUEUED" /><el-option label="运行中" value="RUNNING" /><el-option label="已暂停" value="PAUSED" /><el-option label="已完成" value="COMPLETED" /><el-option label="部分成功" value="PARTIAL" /><el-option label="失败" value="FAILED" /><el-option label="已取消" value="CANCELLED" /></el-select><el-input v-model="taskPageName" class="task-page-search" clearable placeholder="搜索页面名称" :prefix-icon="Search" @keyup.enter="searchTasksByPageName" @clear="clearTaskPageNameSearch"><template #append><el-button :loading="taskPageNameLoading" @click="searchTasksByPageName">搜索</el-button></template></el-input><el-button :icon="Refresh" @click="resetTaskFilters">重置</el-button></el-space>
      <el-space wrap class="task-list-filters">
        <span>已选 {{ selectedTaskIds.length }} / {{ filteredJobs.length }} 个任务</span>
        <el-button :disabled="!filteredJobs.length || batchPrioritySaving || taskPageNameLoading" @click="selectedTaskIds = filteredJobs.map(job => job.id)">跨页全选（{{ filteredJobs.length }}）</el-button>
        <el-select v-model="batchTaskPriority" aria-label="批量任务优先级" style="width: 140px" :disabled="batchPrioritySaving">
          <el-option v-for="option in priorityOptions" :key="option.value" :label="option.label" :value="option.value" />
          <el-option label="恢复默认" :value="-1" />
        </el-select>
        <el-button type="primary" title="一次最多修改 100 个任务" :disabled="!selectedTaskIds.length || selectedTaskIds.length > 100 || prioritySaving.size > 0" :loading="batchPrioritySaving" @click="updateSelectedTaskPriorities">批量修改优先级</el-button>
        <el-button type="danger" plain :icon="Delete" :disabled="!selectedTaskIds.length || batchPrioritySaving || prioritySaving.size > 0 || !!purgeProgress" @click="purgeSelectedTasks">批量删除</el-button>
        <el-button :disabled="!selectedTaskIds.length || batchPrioritySaving" @click="selectedTaskIds = []">清空选择</el-button>
      </el-space>
      <el-table :data="paginatedJobs" :empty-text="taskPageNameApplied ? '没有匹配该页面名称的任务' : filteredJobs.length ? '当前筛选条件下没有任务' : '暂无任务，先从扫描页发起扫描'" @row-click="openWorkflowJob">
        <el-table-column width="48" align="center">
          <template #header><el-checkbox :model-value="allPageTasksSelected" :indeterminate="pagePartlySelected" :disabled="batchPrioritySaving" aria-label="全选当前页任务" @change="selectPageTasks(Boolean($event))" /></template>
          <template #default="{ row }"><span @click.stop><el-checkbox :model-value="selectedTaskIds.includes(row.id)" :disabled="batchPrioritySaving || prioritySaving.has(row.id)" :aria-label="`选择任务 ${row.name}`" @change="selectTask(row.id, Boolean($event))" /></span></template>
        </el-table-column>
        <el-table-column label="任务" min-width="270"><template #default="{ row }"><div class="task-title-cell"><el-tag v-if="sites.find(site => site.id === row.siteId)?.name" class="task-site-tag" size="small" effect="plain" :title="sites.find(site => site.id === row.siteId)?.name">{{ sites.find(site => site.id === row.siteId)?.name }}</el-tag><el-button class="task-title-button" link type="primary" @click.stop="openWorkflowJob(row)">{{ row.name }}</el-button></div></template></el-table-column>
        <el-table-column label="类型" width="110"><template #default="{ row }">{{ row.sourcePageId || ['DOWNLOAD','REVIEW'].includes(row.phase) ? '采集任务' : '扫描任务' }}</template></el-table-column>
        <el-table-column label="优先级" width="125"><template #default="{ row }"><div @click.stop><el-select :model-value="row.priority" size="small" :disabled="batchPrioritySaving || prioritySaving.has(row.id)" aria-label="任务优先级" @change="updateJobPriority(row, $event)"><el-option v-for="option in priorityOptions" :key="option.value" :label="option.label" :value="option.value" /><el-option label="恢复默认" :value="-1" /></el-select></div></template></el-table-column>
        <el-table-column label="进度" min-width="170"><template #default="{ row }"><el-progress :percentage="jobProgress(row)" /></template></el-table-column>
        <el-table-column label="发现页面" prop="pagesFound" width="100" />
        <el-table-column label="已下载图片" prop="imagesDownloaded" width="110" />
        <el-table-column label="状态" width="110"><template #default="{ row }"><el-tag :type="statusType(row.status)">{{ statusLabel(row.status) }}</el-tag></template></el-table-column>
        <el-table-column label="创建时间" width="155"><template #default="{ row }">{{ formatTime(row.createdAt) }}</template></el-table-column>
      </el-table>
      <el-pagination v-if="filteredJobs.length" class="pagination" v-model:current-page="taskPage" v-model:page-size="taskPageSize" :page-sizes="[20, 50, 100]" :total="filteredJobs.length" layout="total, sizes, prev, pager, next, jumper" @size-change="taskPage = 1" />
    </section>

    <section v-else-if="activeTab === 'review'" class="review-workspace" role="tabpanel" :aria-busy="reviewLoading">
      <el-card class="review-toolbar surface-card" shadow="never">
        <div class="card-heading review-heading">
          <div><p class="eyebrow">CURATION WORKSPACE</p><h2>待整理区</h2><p>筛选、去重和标注后，再将图片导入私人图库。</p></div>
          <el-space wrap><el-button :icon="EditPen" @click="batchOrganizeVisible = true">批量整理</el-button><el-button :icon="List" :disabled="!recentImportBatch" @click="importBatchVisible = true">最近导入批次</el-button><el-button :icon="MagicStick" :disabled="!assetTotal && !reviewJobs.length" @click="imageAnalysisVisible = true; loadJobs().catch(() => {})">图片分析</el-button><el-select-v2 v-model="reviewSourcePageId" class="review-job-select" clearable filterable
            placeholder="全部采集页面" :options="reviewPageOptions" :loading="reviewPagesLoading"
            @visible-change="loadReviewSourceOptions"><template #prefix><el-icon><Collection /></el-icon></template></el-select-v2></el-space>
        </div>
      </el-card>
      <el-dialog v-model="batchOrganizeVisible" title="批量整理" width="min(960px, 94vw)" append-to-body class="crawler-controls">
          <div class="organize-grid">
            <el-input v-model="batchNote" clearable placeholder="给选中图片添加备注"><template #prefix><el-icon><EditPen /></el-icon></template></el-input>
            <el-button :disabled="!selectedAssets.size" @click="editSelected">应用备注</el-button>
            <el-select v-model="targetAlbumId" clearable placeholder="目标相册"><template #prefix><el-icon><FolderOpened /></el-icon></template><el-option v-for="album in albums" :key="album.id" :label="album.name" :value="album.id" /></el-select>
            <el-select v-model="targetTagIds" multiple collapse-tags clearable placeholder="入库标签"><template #prefix><el-icon><PriceTag /></el-icon></template><el-option v-for="tag in tags" :key="tag.id" :label="tag.name" :value="tag.id" /></el-select>
          </div>
        <template #footer><el-button @click="batchOrganizeVisible = false">返回待整理区</el-button></template>
      </el-dialog>
      <el-dialog v-model="importBatchVisible" title="最近导入批次" width="min(960px, 94vw)" append-to-body class="crawler-controls">
        <div v-if="recentImportBatch">
          <div class="collapse-title"><strong>最近导入批次 #{{ recentImportBatch.id }}</strong><el-tag :type="['QUEUED','RUNNING'].includes(recentImportBatch.status) ? 'warning' : recentImportBatch.fail ? 'danger' : 'success'" size="small" effect="light" round>{{ recentImportBatch.status }}</el-tag><span>成功 {{ recentImportBatch.success }} · 跳过 {{ recentImportBatch.skipped }} · 失败 {{ recentImportBatch.fail }}</span></div>
          <el-progress v-if="['QUEUED','RUNNING'].includes(recentImportBatch.status)" :percentage="recentImportProgress" :stroke-width="8" />
          <el-radio-group :model-value="importItemStatus" size="small" @change="filterImportItems(String($event))"><el-radio-button value="">全部</el-radio-button><el-radio-button value="SUCCESS">成功</el-radio-button><el-radio-button value="SKIPPED">跳过</el-radio-button><el-radio-button value="FAILED">失败</el-radio-button></el-radio-group>
          <el-table :data="recentImportItems" size="small" empty-text="当前筛选没有明细">
            <el-table-column label="状态" width="100"><template #default="{ row }"><el-tag size="small" :type="row.status === 'FAILED' ? 'danger' : row.status === 'SUCCESS' ? 'success' : 'info'" effect="light">{{ row.status }}</el-tag></template></el-table-column>
            <el-table-column label="待整理图片" width="130"><template #default="{ row }">#{{ row.assetId }}</template></el-table-column>
            <el-table-column label="图库照片" width="130"><template #default="{ row }">{{ row.photoId ? `#${row.photoId}` : '—' }}</template></el-table-column>
            <el-table-column label="说明" prop="errorMessage" min-width="220" />
          </el-table>
        </div>
        <el-empty v-else description="暂无导入批次" />
        <template #footer><el-button @click="importBatchVisible = false">返回待整理区</el-button></template>
      </el-dialog>
      <el-dialog v-model="imageAnalysisVisible" title="图片分析" width="min(960px, 94vw)" append-to-body class="crawler-controls">
        <el-card class="filter-card surface-card" shadow="never">
          <el-form label-position="top" class="review-filter-form">
            <el-form-item label="图片状态"><el-select v-model="assetStatus" :disabled="exactDuplicateOnly || similarOnly" placeholder="全部状态"><el-option label="全部状态" value="" /><el-option label="可入库" value="DOWNLOADED" /><el-option label="已跳过" value="SKIPPED" /><el-option label="已删除" value="DELETED" /><el-option label="图库重复" value="DUPLICATE" /></el-select></el-form-item>
            <el-form-item label="入库状态"><el-select v-model="reviewImportStatus" :disabled="exactDuplicateOnly || similarOnly"><el-option label="未入库（默认）" value="NOT_IMPORTED" /><el-option label="已入库" value="IMPORTED" /><el-option label="全部" value="ALL" /></el-select></el-form-item>
            <el-form-item label="智能筛选"><el-space wrap><el-checkbox v-model="exactDuplicateOnly" border>精确重复</el-checkbox><el-checkbox v-model="similarOnly" border>相似图片</el-checkbox></el-space></el-form-item>
            <el-form-item label="相似度阈值" class="similarity-field"><el-slider v-model="similarityThreshold" :min="0" :max="16" show-input /><el-button :icon="MagicStick" :loading="busy === 'similarity'" @click="analyzeSimilarity">分析</el-button></el-form-item>
          </el-form>
          <el-divider />
          <el-descriptions :column="4" class="review-stats">
            <el-descriptions-item label="待整理图片">{{ assetTotal }}</el-descriptions-item>
            <el-descriptions-item label="本页可见">{{ reviewAssets.length }}</el-descriptions-item>
            <el-descriptions-item label="精确重复组">{{ duplicateHashes.size }}</el-descriptions-item>
            <el-descriptions-item label="已删除">{{ deletedAssets.length }}</el-descriptions-item>
          </el-descriptions>
        </el-card>
        <template #footer><el-button @click="imageAnalysisVisible = false">返回待整理区</el-button></template>
      </el-dialog>
      <el-empty v-if="!reviewLoading && !assetTotal && !reviewJobs.length" class="surface-card review-empty" description="暂无待整理图片，完成图片采集后会出现在这里" :image-size="110" />
      <template v-else>

        <el-card class="selection-bar surface-card" shadow="never">
          <div class="selection-summary"><el-checkbox :model-value="selectedAssets.size > 0" @change="toggleAllDownloadable">已选择 <strong>{{ selectedAssets.size }}</strong> 张</el-checkbox><el-button link type="primary" @click="selectAllDownloadable">选择本页可入库图片</el-button></div>
          <el-space wrap><el-button :disabled="!selectedAssets.size" @click="skipSelectedNextTime">以后跳过</el-button><el-button :icon="Delete" :disabled="!selectedAssets.size" @click="deleteSelected">删除</el-button><el-button type="primary" :icon="Download" round :loading="busy === 'import'" :disabled="!selectedAssets.size" @click="importSelected()">导入图库</el-button></el-space>
        </el-card>

        <div class="asset-grid">
          <el-card v-for="asset in reviewAssets" :key="asset.id" v-review-thumbnail="asset.id" class="asset-card surface-card review-asset-card" :class="{ selected: selectedAssets.has(asset.id), 'is-importing': pendingImportAssetIds.has(asset.id) }" shadow="hover" @click="asset.status === 'DOWNLOADED' && !pendingImportAssetIds.has(asset.id) && toggleAsset(asset.id)">
            <div class="asset-preview">
              <img v-if="showCrawlerImages && previewImages[asset.id]" :src="previewImages[asset.id]" class="review-thumbnail" alt="" decoding="async" />
              <div v-else class="placeholder"><el-icon><Picture /></el-icon><span>{{ missingThumbnails.has(asset.id) ? '可打开原图' : assetStatusLabel(asset) }}</span></div>
              <el-button class="task-image-preview-button" circle size="small" :icon="View" v-if="showCrawlerImages" :disabled="!canPreviewAsset(asset)" title="预览图片" aria-label="预览图片" @click.stop="openAssetPreview(asset)" />
              <el-checkbox v-if="asset.status === 'DOWNLOADED'" class="asset-check" :disabled="pendingImportAssetIds.has(asset.id)" :model-value="selectedAssets.has(asset.id)" @click.stop @change="toggleAsset(asset.id)" />
              <div class="asset-badges"><el-tag v-if="asset.exactDuplicateCount > 1" size="small" type="warning" effect="dark" round>重复 × {{ asset.exactDuplicateCount }}</el-tag><el-tag v-if="asset.similarityCount > 1" size="small" type="primary" effect="dark" round>相似 × {{ asset.similarityCount }}</el-tag></div>

              <div class="review-card-overlay">
                <div class="review-card-caption">
                  <strong class="review-card-label review-card-name" :title="asset.originalFilename">{{ asset.originalFilename || ('图片 #' + asset.id) }}</strong>
                  <span class="review-card-label">{{ asset.width || '?' }} × {{ asset.height || '?' }} · {{ formatBytes(asset.fileSize) }}</span>
                </div>
                <div class="review-card-states">
                  <span class="review-card-label">{{ pendingImportAssetIds.has(asset.id) ? '入库中' : assetStatusLabel(asset) }}</span>
                  <span v-if="asset.libraryDuplicate" class="review-card-label">图库已有</span>
                  <span v-if="asset.libraryTrashDuplicate" class="review-card-label review-card-warning">回收站已有</span>
                  <span v-if="asset.errorMessage" class="review-card-label review-card-warning review-card-error" :title="asset.errorMessage">{{ asset.errorMessage }}</span>
                </div>
              </div>
            </div>
          </el-card>
        </div>
        <el-pagination class="pagination" layout="total, sizes, prev, pager, next, jumper" :page-sizes="reviewPageSizes" :current-page="assetPage + 1" :page-size="reviewPageSize" @size-change="changeReviewPageSize" :total="assetTotal" @current-change="changeAssetPage" />
        <el-collapse v-if="deletedAssets.length" class="deleted-collapse surface-card"><el-collapse-item :title="`已删除（${deletedAssets.length}）`" name="deleted"><el-table :data="deletedAssets" size="small"><el-table-column label="文件" prop="originalFilename" min-width="240" /><el-table-column label="大小" width="120"><template #default="{ row }">{{ formatBytes(row.fileSize) }}</template></el-table-column><el-table-column label="" width="90"><template #default="{ row }"><el-button link type="primary" @click="restoreDeleted(row)">恢复</el-button></template></el-table-column></el-table></el-collapse-item></el-collapse>
      </template>
    </section>

    <section v-else-if="activeTab === 'skips'" class="skip-workspace" role="tabpanel">
      <el-card class="surface-card" shadow="never">
        <template #header><div class="card-heading"><div><p class="eyebrow">PERSISTENT EXCLUSIONS</p><h2>跳过图片管理</h2><p>这些图片 URL 再次出现时会留下来源记录，但不会下载文件。</p></div><el-tag type="info" round>{{ skipTotal }} 条</el-tag></div></template>
        <el-input v-model="skipQuery" class="page-search" clearable placeholder="搜索图片 URL" :prefix-icon="Search" @keyup.enter="searchImageSkips" @clear="searchImageSkips"><template #append><el-button @click="searchImageSkips">搜索</el-button></template></el-input>
        <el-pagination class="pagination" layout="total, prev, pager, next, jumper" :disabled="skipLoading" :current-page="skipPage + 1" :page-size="50" :total="skipTotal" @current-change="changeSkipPage" />
        <el-space wrap class="skip-cleanup-settings"><span>删除后自动清理原文件：</span><el-input-number v-model="retentionMinutes" :min="1" :max="43200" :precision="0" /><span>分钟（默认 60）</span><el-button :loading="retentionSaving" @click="saveRetention">保存</el-button><small>仅影响之后的删除；清理后无法恢复原文件。</small></el-space>
        <div v-loading="skipLoading" class="skip-results" aria-label="跳过图片列表" :aria-busy="skipLoading">
          <el-empty v-if="!imageSkips.length && !skipLoading" description="暂无永久跳过的图片" />
          <div v-else class="skip-card-grid">
            <article v-for="skip in imageSkips" :key="skip.id" class="skip-image-card">
              <span v-if="hideImages" class="skip-image-placeholder">图片已隐藏</span>
              <span v-else-if="skipImageErrors.has(skip.id)" class="skip-image-placeholder">暂无本地缩略图</span>
              <StaticPhotoImage v-else-if="skipThumbnailUrls[skip.id]" :key="skipThumbnailUrls[skip.id]" class="skip-card-image" :src="skipThumbnailUrls[skip.id]" alt="跳过的图片缩略图" @error="skipImageErrors.add(skip.id)" style="object-fit:contain" />
              <div class="skip-card-copy">
                <el-link :href="skip.imageUrl" target="_blank" rel="noopener noreferrer" type="primary" class="skip-card-url" :title="skip.imageUrl">{{ skip.imageUrl }}</el-link>
                <p class="skip-card-source" :title="skip.sourcePageUrl || ''">来源：{{ skip.sourcePageUrl || '未记录来源' }}</p>
                <p>{{ skip.reason || '永久跳过' }}</p>
                <div class="skip-card-meta"><el-tag size="small" type="info">已跳过 {{ skip.skipCount }} 次</el-tag><time>{{ formatTime(skip.createdAt) }}</time></div>
                <el-button type="primary" plain @click="removeImageSkip(skip)">恢复采集</el-button>
              </div>
            </article>
          </div>
        </div>
        <el-pagination class="pagination" layout="total, prev, pager, next, jumper" :disabled="skipLoading" :current-page="skipPage + 1" :page-size="50" :total="skipTotal" @current-change="changeSkipPage" />
      </el-card>
    </section>

    <el-dialog v-model="siteConfigurationVisible" :title="`${siteForm.name || '采集网站'} · 配置`" width="min(1040px, calc(100vw - 28px))" top="5vh" class="crawler-controls site-configuration-dialog" append-to-body destroy-on-close>
      <div v-loading="siteConfigurationLoading" class="site-configuration-content">
        <el-tabs v-model="siteConfigurationTab" class="site-configuration-tabs" stretch>
          <el-tab-pane label="网站设置" name="basic" />
          <el-tab-pane label="解析规则" name="rules" />
          <el-tab-pane label="扫描页" name="scans" />
          <el-tab-pane label="采集队列" name="queues" />
        </el-tabs>
        <div v-if="!siteConfigurationLoading" class="site-configuration-panels">
          <el-card v-show="siteConfigurationTab === 'basic'" class="site-editor surface-card" shadow="never">
            <template #header><div class="card-heading"><div><p class="eyebrow">SITE SETTINGS</p><h2>{{ activeSiteId ? '网站配置' : '选择网站' }}</h2><p v-if="activeSiteId">入口、访问边界与单次任务上限。</p></div><el-button v-if="activeSiteId" type="primary" :icon="CircleCheck" round @click="saveSite">保存更改</el-button></div></template>
            <el-form v-if="activeSiteId" :model="siteForm" label-position="top" class="mac-form">
              <el-row :gutter="16">
                <el-col :xs="24" :md="10"><el-form-item label="网站名称"><el-input v-model="siteForm.name" placeholder="例如：家庭活动图库" /></el-form-item></el-col>
                <el-col :xs="24" :md="14"><el-form-item label="网站入口"><el-input v-model="siteForm.startUrl" placeholder="https://example.com/gallery" /></el-form-item></el-col>
                <el-col :span="24"><el-form-item label="不允许访问的域名"><el-input v-model="siteForm.blockedHosts" placeholder="留空默认允许所有公网域名；多个域名用逗号分隔"><template #prefix><el-icon><Connection /></el-icon></template></el-input></el-form-item></el-col>
              </el-row>
              <el-alert type="info" :closable="false" title="扫描入口与周期请在当前配置弹窗的“扫描页”标签中管理。" />
              <SiteInspectionNetwork v-model:mode="siteForm.inspectionProxyMode" v-model:proxy-id="siteForm.inspectionProxyId"
                :proxies="inspectionProxies" :loading="inspectionBusy === 'edit'"
                @refresh="loadInspectionProxies" @inspect="inspectSite('edit')" />
              <el-alert v-if="siteInfo" type="success" :closable="false" :title="siteInfo.title || '网页未提供标题'">
                <template #default><p>{{ siteInfo.description || '网页未提供简介' }}</p><p>{{ siteInfo.finalUrl }}</p></template>
              </el-alert>
              <el-divider content-position="left"><el-icon><Setting /></el-icon>&nbsp;安全上限</el-divider>
              <el-row :gutter="16">
                <el-col :xs="24" :sm="8"><el-form-item label="列表页"><el-input-number v-model="siteForm.maxListPages" :min="1" :max="1000" controls-position="right" /></el-form-item></el-col>
                <el-col :xs="24" :sm="8"><el-form-item label="图片页"><el-input-number v-model="siteForm.maxDetailPages" :min="1" :max="20000" controls-position="right" /></el-form-item></el-col>
                <el-col :xs="24" :sm="8"><el-form-item label="图片数量"><el-input-number v-model="siteForm.maxImages" :min="1" :max="50000" controls-position="right" /></el-form-item></el-col>
                <el-col :xs="24" :sm="8"><el-form-item label="同域请求间隔（毫秒）"><el-input-number v-model="siteForm.minRequestIntervalMillis" :min="0" :max="60000" :step="1000" controls-position="right" /></el-form-item></el-col>
                <el-col :xs="24" :sm="8"><el-form-item label="同图床连续超时次数"><el-input-number v-model="siteForm.imageHostTimeoutThreshold" :min="1" :max="20" :precision="0" controls-position="right" /></el-form-item></el-col>
                <el-col :span="24"><p class="muted">默认 3 次；同一任务内同图床连续达到该次数超时后，后续图片快速失败并可重试。新启动或重试的任务按此设置执行。</p></el-col>
              </el-row>
            </el-form>
            <el-empty v-else description="从左侧选择网站，或新建一个采集来源" :image-size="80"><el-button type="primary" :icon="Plus" @click="openNewSiteDialog">新增网站</el-button></el-empty>
          </el-card>

          <el-card v-show="siteConfigurationTab === 'rules'" class="rule-editor surface-card" shadow="never">
            <template #header><div class="card-heading"><div><p class="eyebrow">PARSING RULES</p><h2>解析规则</h2><p>定义怎样发现详情页并提取原图。</p></div><el-button :icon="Plus" round :disabled="!activeSiteId" @click="newRule">新增规则</el-button></div></template>
            <el-empty v-if="!activeSiteId" description="选择网站后配置解析规则" :image-size="76" />
            <div v-else class="rule-workspace">
              <aside class="rule-sidebar">
                <el-menu v-if="rules.length" :default-active="String(form.id || '')" class="source-menu" @select="selectRuleById">
                  <el-menu-item v-for="rule in rules" :key="rule.id" :index="String(rule.id)">
                    <div class="menu-copy"><strong>{{ rule.name }}</strong><small>{{ rule.enabled ? '当前生效规则' : '已停用' }}</small></div>
                    <el-tag v-if="rule.enabled" size="small" type="success" effect="light" round>生效</el-tag>
                  </el-menu-item>
                </el-menu>
                <el-empty v-else description="暂无规则" :image-size="56" />
              </aside>
              <el-form :model="form" label-position="top" class="mac-form rule-form">
                <el-row :gutter="16">
                  <el-col :xs="24" :md="16"><el-form-item label="规则名称"><el-input v-model="form.name" placeholder="例如：默认图片解析" /></el-form-item></el-col>
                  <el-col :xs="24" :md="8"><el-form-item label="任务状态"><el-switch v-model="form.enabled" inline-prompt active-text="生效" inactive-text="停用" /></el-form-item></el-col>
                </el-row>
                <el-divider content-position="left">链接发现</el-divider>
                <el-row :gutter="16">
                  <el-col :xs="24" :md="12"><el-form-item label="图片页链接选择器"><el-input v-model="form.detailSelector" placeholder="CSS 选择器" /></el-form-item></el-col>
                  <el-col :xs="24" :md="12"><el-form-item label="列表下一页选择器"><el-input v-model="form.nextSelector" placeholder="可留空" /></el-form-item></el-col>
                  <el-col :xs="24" :md="12"><el-form-item label="URL 必须包含"><el-input v-model="form.detailUrlIncludes" placeholder="多个片段用逗号分隔" /></el-form-item></el-col>
                  <el-col :xs="24" :md="12"><el-form-item label="URL 排除片段"><el-input v-model="form.detailUrlExcludes" placeholder="多个片段用逗号分隔" /></el-form-item></el-col>
                </el-row>
                <el-divider content-position="left">原图提取</el-divider>
                <el-row :gutter="16">
                  <el-col :xs="24" :md="12"><el-form-item label="图片选择器"><el-input v-model="form.imageSelector" placeholder="例如 img.gallery-image" /></el-form-item></el-col>
                  <el-col :xs="24" :md="12"><el-form-item label="图片属性优先级"><el-input v-model="form.imageAttributes" placeholder="data-original,data-src,src" /></el-form-item></el-col>
                  <el-col :xs="24" :md="12"><el-form-item label="图片 URL 必须包含"><el-input v-model="form.imageUrlIncludes" placeholder="可留空" /></el-form-item></el-col>
                  <el-col :xs="24" :md="12"><el-form-item label="图片 URL 排除片段"><el-input v-model="form.imageUrlExcludes" placeholder="例如 thumb,avatar" /></el-form-item></el-col>
                  <el-col :xs="24" :md="12"><el-form-item label="详情下一页选择器"><el-input v-model="form.detailNextSelector" placeholder="可留空" /></el-form-item></el-col>
                  <el-col :xs="24" :md="12"><el-form-item label="每个详情页组上限"><el-input-number v-model="form.maxPagesPerDetail" :min="1" :max="100" controls-position="right" /></el-form-item></el-col>
                </el-row>
                <div class="form-actions"><el-button :icon="VideoPlay" :loading="busy === 'preview'" @click="testRule">测试规则</el-button><el-button :icon="CircleCheck" @click="saveRule()">保存规则</el-button><el-button type="primary" :icon="Search" @click="siteConfigurationTab = 'scans'">管理扫描页</el-button></div>
              </el-form>
            </div>
            <el-alert v-if="previewImageError" class="preview-error" type="warning" show-icon :closable="false" :title="`首个图片页解析失败：${previewImageError}`" />
            <el-collapse v-if="previewUrls.length || previewImageUrls.length" class="preview-collapse">
              <el-collapse-item v-if="previewUrls.length" :title="`图片页链接预览（${previewUrls.length}）`" name="pages"><el-scrollbar max-height="220px"><div class="url-list"><el-link v-for="url in previewUrls" :key="url" :href="url" target="_blank" type="primary">{{ url }}</el-link></div></el-scrollbar></el-collapse-item>
              <el-collapse-item v-if="previewImageUrls.length" :title="`原图地址预览（${previewImageUrls.length}）`" name="images"><el-scrollbar max-height="220px"><div class="url-list"><el-link v-for="url in previewImageUrls" :key="url" :href="url" target="_blank" type="primary">{{ url }}</el-link></div></el-scrollbar></el-collapse-item>
            </el-collapse>
          </el-card>
          <CrawlWorkflowPanel :refresh-interval="autoRefreshInterval" v-if="(siteConfigurationTab === 'scans' || siteConfigurationTab === 'queues') && activeSiteId"
            :key="`${activeSiteId}-${siteConfigurationTab}`" :mode="siteConfigurationTab"
            :scoped-site-id="activeSiteId" :sites="sites.filter(site => site.id === activeSiteId)"
            :jobs="jobs.filter(job => job.siteId === activeSiteId)" @open-job="openWorkflowJob" @changed="loadJobs" />
        </div>
      </div>
      <template #footer><el-button round @click="siteConfigurationVisible = false">关闭</el-button></template>
    </el-dialog>

    <el-dialog append-to-body v-model="siteDialogVisible" class="crawler-controls site-dialog" width="min(680px, calc(100vw - 28px))" destroy-on-close align-center @closed="resetCreateSiteForm">
      <template #header><div class="dialog-heading"><span class="dialog-icon"><el-icon><Connection /></el-icon></span><div><h2>新增采集网站</h2><p>设置采集入口与访问边界，创建后再配置解析规则。</p></div></div></template>
      <el-alert class="preset-alert" type="info" show-icon :closable="false" title="已为目标图片版准备站点适配：识别 ess-data 原图，并按 robots.txt 每 10 秒请求一次。">
        <template #default><el-button type="primary" link @click="applyT66yPreset">填入 t66y 图片版预设</el-button></template>
      </el-alert>
      <el-form :model="createSiteForm" label-position="top" class="mac-form site-dialog-form">
        <el-row :gutter="16">
          <el-col :xs="24" :md="10"><el-form-item label="网站名称" required><el-input v-model="createSiteForm.name" autofocus placeholder="例如：家庭活动图库" /></el-form-item></el-col>
          <el-col :xs="24" :md="14"><el-form-item label="网站入口" required><el-input v-model="createSiteForm.startUrl" placeholder="https://example.com/gallery" /></el-form-item></el-col>
          <el-col :span="24"><el-form-item label="不允许访问的域名"><el-input v-model="createSiteForm.blockedHosts" placeholder="留空默认允许所有公网域名；多个域名用逗号分隔" /></el-form-item></el-col>
        </el-row>
              <el-alert type="info" :closable="false" title="创建网站后，可在网站配置弹窗的“扫描页”标签中添加入口和设置周期。" />
        <SiteInspectionNetwork v-model:mode="createSiteForm.inspectionProxyMode" v-model:proxy-id="createSiteForm.inspectionProxyId"
          :proxies="inspectionProxies" :loading="inspectionBusy === 'create'"
          @refresh="loadInspectionProxies" @inspect="inspectSite('create')" />
        <el-alert v-if="createSiteInfo" type="success" :closable="false" :title="createSiteInfo.title || '网页未提供标题'">
          <template #default><p>{{ createSiteInfo.description || '网页未提供简介' }}</p><p>{{ createSiteInfo.finalUrl }}</p></template>
        </el-alert>
        <el-divider content-position="left"><el-icon><Setting /></el-icon>&nbsp;单次任务安全上限</el-divider>
        <el-row :gutter="16">
          <el-col :xs="24" :sm="8"><el-form-item label="列表页"><el-input-number v-model="createSiteForm.maxListPages" :min="1" :max="1000" controls-position="right" /></el-form-item></el-col>
          <el-col :xs="24" :sm="8"><el-form-item label="图片页"><el-input-number v-model="createSiteForm.maxDetailPages" :min="1" :max="20000" controls-position="right" /></el-form-item></el-col>
          <el-col :xs="24" :sm="8"><el-form-item label="图片数量"><el-input-number v-model="createSiteForm.maxImages" :min="1" :max="50000" controls-position="right" /></el-form-item></el-col>
          <el-col :xs="24" :sm="8"><el-form-item label="同域请求间隔（毫秒）"><el-input-number v-model="createSiteForm.minRequestIntervalMillis" :min="0" :max="60000" :step="1000" controls-position="right" /></el-form-item></el-col>
                <el-col :xs="24" :sm="8"><el-form-item label="同图床连续超时次数"><el-input-number v-model="createSiteForm.imageHostTimeoutThreshold" :min="1" :max="20" :precision="0" controls-position="right" /></el-form-item></el-col>
                <el-col :span="24"><p class="muted">默认 3 次；同一任务内同图床连续达到该次数超时后，后续图片快速失败并可重试。新启动或重试的任务按此设置执行。</p></el-col>
        </el-row>
        <el-alert type="info" show-icon :closable="false" title="默认允许访问公网域名；黑名单包含其子域名，页面、图片及重定向均会校验。" />
      </el-form>
      <template #footer><el-button round @click="siteDialogVisible = false">取消</el-button><el-button type="primary" :icon="Plus" round :loading="siteSaveBusy" @click="createSite">创建网站</el-button></template>
    </el-dialog>

    <el-dialog append-to-body v-model="pageAssetsDialogVisible" width="min(980px, calc(100vw - 28px))" destroy-on-close class="crawler-controls">
      <template #header><div class="dialog-heading"><span class="dialog-icon"><el-icon><Picture /></el-icon></span><div><h2>{{ selectedSourcePage?.name || '链接采集结果' }}</h2><p>{{ selectedSourcePage?.url }}</p></div></div></template>
      <el-alert v-if="!pageAssets.length" type="info" :closable="false" :title="selectedSourcePage?.errorMessage || '这个链接暂无图片记录；请查看任务执行状态及页面失败原因。'" />
      <div v-else class="asset-grid page-result-grid">
        <el-card v-for="asset in pageAssets" :key="asset.id" class="asset-card surface-card" shadow="never">
          <div class="asset-preview"><el-image v-if="showCrawlerImages && previewImages[asset.id]" :src="previewImages[asset.id]" fit="cover" /><div v-else class="placeholder"><el-icon><Picture /></el-icon><span>{{ assetStatusLabel(asset) }}</span></div></div>
          <div class="asset-copy"><strong :title="asset.originalFilename">{{ asset.originalFilename || `图片 #${asset.id}` }}</strong><small>{{ assetStatusLabel(asset) }} · {{ formatBytes(asset.fileSize) }}</small><small :title="asset.imageUrl">{{ asset.imageUrl }}</small><small v-if="asset.errorMessage" :title="asset.errorMessage">{{ asset.errorMessage }}</small></div>
        </el-card>
      </div>
      <el-pagination v-if="pageAssetsTotal > 48" class="pagination" layout="prev, pager, next, total" :current-page="pageAssetsPage + 1" :page-size="48" :total="pageAssetsTotal" @current-change="changePageAssetsPage" />
    </el-dialog>
    <el-drawer v-model="taskDrawerVisible" title="任务进度与详情" size="min(1000px, 96vw)" append-to-body destroy-on-close class="crawler-controls task-detail-drawer">
      <el-card class="task-detail surface-card" shadow="never">
        <template v-if="activeJob" #header>
          <div class="card-heading task-title"><div><p class="eyebrow">{{ phaseLabel(activeJob.phase) }}</p><h2>{{ activeJob.name }}</h2><p>创建于 {{ formatTime(activeJob.createdAt) }}</p></div><el-tag :type="statusType(activeJob.status)" effect="light" round size="large">{{ statusLabel(activeJob.status) }}</el-tag></div>
        </template>
        <template v-if="activeJob">
          <div class="progress-card"><div><strong>{{ ['DOWNLOAD', 'REVIEW'].includes(activeJob.phase) ? '图片采集进度' : '任务进度' }}</strong><span>{{ detailProgress(activeJob) }}%</span></div><el-progress :percentage="detailProgress(activeJob)" :stroke-width="10" :show-text="false" /><small v-if="['DOWNLOAD', 'REVIEW'].includes(activeJob.phase) && imageProgress.total">已处理 {{ imageProgress.processed }} / {{ imageProgress.total }} 张 · 下载成功 {{ imageProgress.downloaded }} 张</small></div>
          <el-descriptions :column="3" border class="job-stats">
            <el-descriptions-item label="优先级"><el-select :model-value="activeJob.priority" size="small" :disabled="prioritySaving.has(activeJob.id)" aria-label="当前任务优先级" @change="updateJobPriority(activeJob, $event)"><el-option v-for="option in priorityOptions" :key="option.value" :label="option.label" :value="option.value" /><el-option label="恢复默认" :value="-1" /></el-select></el-descriptions-item>
            <el-descriptions-item label="已扫描列表页">{{ activeJob.listProcessed }}</el-descriptions-item>
            <el-descriptions-item label="已发现图片页">{{ activeJob.pagesFound }}</el-descriptions-item>
            <el-descriptions-item label="已处理图片页">{{ activeJob.pagesProcessed }}</el-descriptions-item>
            <el-descriptions-item v-if="['DOWNLOAD', 'REVIEW'].includes(activeJob.phase)" label="已解析图片链接">{{ assetTotal }}</el-descriptions-item>
            <el-descriptions-item label="已下载图片">{{ activeJob.imagesDownloaded }}</el-descriptions-item>
            <el-descriptions-item label="失败项目">{{ activeJob.failCount }}</el-descriptions-item>
            <el-descriptions-item label="任务总耗时">{{ taskDuration(activeJob.createdAt, activeJob.finishedAt) }}（含排队与重试等待）</el-descriptions-item>
            <el-descriptions-item label="执行次数">{{ activeJob.attemptCount }}</el-descriptions-item>
          </el-descriptions>
          <h3>重试记录</h3>
          <el-table :data="retryHistory" empty-text="暂无重试记录，历史重试未保存明细" max-height="280">
            <el-table-column label="方式" width="90"><template #default="{ row }">{{ row.retryType === 'AUTO' ? '自动重试' : '手动重试' }}</template></el-table-column>
            <el-table-column label="排队时间" min-width="170"><template #default="{ row }">{{ retryTime(row.queuedAt) }}</template></el-table-column>
            <el-table-column label="开始时间" min-width="170"><template #default="{ row }">{{ retryTime(row.startedAt) }}</template></el-table-column>
            <el-table-column label="结束时间" min-width="170"><template #default="{ row }">{{ retryTime(row.finishedAt) }}</template></el-table-column>
            <el-table-column label="结果" min-width="120"><template #default="{ row }">{{ ({ QUEUED: '排队中', RUNNING: '执行中', COMPLETED: '成功', PARTIAL: '部分成功', FAILED: '失败', PAUSED: '已暂停', CANCELLED: '已取消' } as Record<string, string>)[row.result] || row.result }}</template></el-table-column>
            <el-table-column prop="message" label="结果说明" min-width="200" show-overflow-tooltip />
          </el-table>
          <el-alert v-if="activeJob.errorMessage" type="error" show-icon :title="activeJob.errorMessage" :closable="false" />
          <el-space class="task-actions" wrap>
            <el-button v-if="['DISCOVERY','AWAITING_CONFIRMATION'].includes(activeJob.phase)" type="primary" :icon="Download" round @click="taskDrawerVisible = false; activeTab = 'pages'">前往待采集页</el-button>
            <el-button v-if="['RUNNING','QUEUED'].includes(activeJob.status)" round @click="controlJob('pause')">暂停任务</el-button>
            <el-button v-if="['PAUSED','FAILED','PARTIAL'].includes(activeJob.status) || (activeJob.phase === 'REVIEW' && activeJob.status === 'COMPLETED' && assetTotal === 0)" type="primary" plain round @click="controlJob('resume')">继续 / 重试</el-button>
            <el-button v-if="!['COMPLETED','CANCELLED'].includes(activeJob.status)" type="danger" plain round @click="controlJob('cancel')">取消任务</el-button>
            <el-button v-if="['DOWNLOAD', 'REVIEW'].includes(activeJob.phase)" type="danger" plain :disabled="!!busy || ['RUNNING','QUEUED'].includes(activeJob.status)" :loading="busy === 'delete-downloads'" @click="deleteDownloadedFiles()">删除所有已下载图片</el-button>
            <el-button v-if="activeJob.phase === 'REVIEW'" type="primary" plain round @click="taskDrawerVisible = false; activeTab = 'review'">进入待整理区</el-button>
            <el-button type="danger" link :icon="Delete" @click="purgeJob">永久清理</el-button>
          </el-space>
          <el-tabs v-model="taskDetailTab" class="task-detail-tabs">
          <el-tab-pane v-if="['DISCOVERY', 'AWAITING_CONFIRMATION'].includes(activeJob.phase)" label="扫描结果" name="scan-results">
            <p>共发现 {{ scanResults.totalElements }} 个 URL · 新增 {{ scanResults.newCount }} · 历史重复 {{ scanResults.duplicateCount }}</p>
            <el-alert type="info" :closable="false" title="新增 URL 会进入待采集页；历史重复 URL 不会重复添加。同一 URL 在本次扫描中多次出现会合并，并累计出现次数。历史任务仅能展示已保存的新增记录。" />
            <el-table :data="scanResults.content" empty-text="暂无扫描结果" style="flex: 1; min-height: 0" height="100%">
              <el-table-column label="标题 / URL" min-width="360"><template #default="{ row }"><div>{{ row.name || '未获取标题' }}</div><small class="source-page-url">{{ row.url }}</small></template></el-table-column>
              <el-table-column label="扫描结果" width="130"><template #default="{ row }"><el-tag :type="row.result === 'NEW' ? 'success' : 'info'">{{ row.result === 'NEW' ? '新增' : '历史重复' }}</el-tag></template></el-table-column>
              <el-table-column label="本次出现次数" prop="occurrences" width="130" />
            </el-table>
            <el-pagination class="pagination" layout="prev, pager, next, total" :current-page="scanResultPage + 1" :page-size="50" :total="scanResults.totalElements" @current-change="changeScanResultPage" />
          </el-tab-pane>
          <el-tab-pane label="图片采集列表" name="images" class="image-assets-pane">
          <el-empty v-if="!['DOWNLOAD', 'REVIEW'].includes(activeJob.phase)" description="扫描任务负责发现图片页，采集图片后会在这里展示结果。" />
          <el-alert v-if="activeJob.phase === 'REVIEW' && assetTotal === 0" type="warning" show-icon :closable="false" title="任务结束，但没有图片记录。请查看图片页清单中的失败原因；历史任务未记录解析原因，可点击继续 / 重试重新诊断。" />
          <div v-if="['DOWNLOAD', 'REVIEW'].includes(activeJob.phase)" class="image-list-toolbar"><p v-if="activeJob.phase === 'DOWNLOAD'">先解析所有图片链接，再按顺序下载；{{ showCrawlerImages ? '下载完成后显示缩略图。' : '图片显示已关闭，仍可查看下载状态和失败原因。' }}</p><el-radio-group v-model="taskAssetView" size="small" aria-label="图片列表视图"><el-radio-button value="table">表格</el-radio-button><el-radio-button value="cards">卡片</el-radio-button></el-radio-group></div>
          <el-space v-if="['DOWNLOAD', 'REVIEW'].includes(activeJob.phase)" wrap class="image-list-toolbar">
            <el-button :disabled="!!busy" @click="selectTaskPageAssets()">选择本页可入库图片</el-button>
            <span>已选择 {{ taskImageAssets.filter(asset => selectedAssets.has(asset.id) && taskAssetSelectable(asset)).length }} 张</span>
            <el-button :disabled="!!busy" @click="selectedAssets = new Set()">取消选择</el-button>
            <el-button type="primary" :icon="Download" :loading="busy === 'import'" :disabled="!!busy || !taskImageAssets.some(asset => selectedAssets.has(asset.id) && taskAssetSelectable(asset))" @click="importTaskSelected()">批量入库</el-button>
          </el-space>
          <el-table v-if="['DOWNLOAD', 'REVIEW'].includes(activeJob.phase) && taskAssetView === 'table'" :data="taskImageAssets" height="100%" class="task-image-table" :empty-text="['RUNNING', 'QUEUED'].includes(activeJob.status) ? '正在等待解析图片地址' : '没有解析出的图片记录，请查看图片页清单中的原因'">
            <el-table-column label="选择" width="64"><template #default="{ row }"><el-checkbox :model-value="selectedAssets.has(row.id)" :disabled="!!busy || !taskAssetSelectable(row)" :aria-label="`选择图片 ${row.id}`" @change="toggleAsset(row.id)" /></template></el-table-column>
            <el-table-column label="入库状态" width="110"><template #default="{ row }"><el-tag v-if="taskAssetImported(row)" type="success" size="small">已入库</el-tag><el-tag v-else-if="pendingImportAssetIds.has(row.id)" size="small">入库中</el-tag><span v-else>未入库</span></template></el-table-column>
            <el-table-column label="预览" width="90"><template #default="{ row }"><el-image v-if="showCrawlerImages && previewImages[row.id]" :src="previewImages[row.id]" fit="contain" style="width: 64px; height: 64px" /><span v-else>—</span></template></el-table-column>
            <el-table-column label="图片 URL" prop="imageUrl" min-width="240" show-overflow-tooltip />
            <el-table-column label="状态" width="150"><template #default="{ row }">{{ assetStatusLabel(row) }}</template></el-table-column>
            <el-table-column label="采集耗时" width="135"><template #default="{ row }"><span class="download-timer" :class="{ 'is-running': imageIsDownloading(row) }" role="timer" aria-live="off" title="本次采集耗时，包含等待、重试和图片处理；重试任务后重新计时"><i v-if="imageIsDownloading(row)" class="download-timer-dot" aria-hidden="true" />{{ imageElapsedLabel(row) }}</span></template></el-table-column>
            <el-table-column label="代理节点" width="150"><template #default="{ row }"><el-tag v-if="row.id === imageProgress.runningAsset?.id && imageProgress.currentProxyName" size="small" effect="plain">{{ imageProgress.currentProxyName }}</el-tag><span v-else>—</span></template></el-table-column>
            <el-table-column label="失败原因" prop="errorMessage" min-width="180" show-overflow-tooltip />
          </el-table>
          <div v-else-if="['DOWNLOAD', 'REVIEW'].includes(activeJob.phase) && taskAssetView === 'cards'" class="task-image-cards" :aria-label="`图片列表，共 ${assetTotal} 张`">
            <article v-for="asset in taskImageAssets" :key="asset.id" class="task-image-card">
              <div class="task-image-card-preview">
                <el-image v-if="showCrawlerImages && previewImages[asset.id]" :src="previewImages[asset.id]" fit="contain" />
                <div v-else class="placeholder"><el-icon><Picture /></el-icon><span>{{ assetStatusLabel(asset) }}</span></div>
                <span class="task-image-info-tag task-image-type-tag">{{ imageTypeLabel(asset) }}</span>
                <span class="task-image-info-tag task-image-dimensions-tag">{{ asset.width && asset.height ? `${asset.width} × ${asset.height}` : '未知尺寸' }} · {{ asset.fileSize ? formatBytes(asset.fileSize) : '未知大小' }}</span>
                <span v-if="asset.id === imageProgress.runningAsset?.id && imageProgress.currentProxyName" class="task-image-info-tag task-image-proxy-tag">代理：{{ imageProgress.currentProxyName }}</span>
                <el-button class="task-image-preview-button" circle size="small" :icon="View" v-if="showCrawlerImages" :disabled="!canPreviewAsset(asset)" title="预览图片" aria-label="预览图片" @click.stop="openAssetPreview(asset)" />
                <div v-if="asset.status === 'RUNNING' && activeJob.status === 'RUNNING'" class="task-image-download-mask"><el-icon class="is-loading"><Loading /></el-icon><strong>正在下载</strong><span class="download-timer is-running" role="timer" aria-live="off"><i class="download-timer-dot" aria-hidden="true" />{{ imageElapsedLabel(asset) }}</span><span class="task-image-progress-track"><i /></span></div>
              </div>
              <el-space class="task-image-timing-row"><el-checkbox :model-value="selectedAssets.has(asset.id)" :disabled="!!busy || !taskAssetSelectable(asset)" :aria-label="`选择图片 ${asset.id}`" @change="toggleAsset(asset.id)">选择</el-checkbox><el-tag v-if="taskAssetImported(asset)" type="success" size="small">已入库</el-tag><el-tag v-else-if="pendingImportAssetIds.has(asset.id)" size="small">入库中</el-tag></el-space>
              <div class="task-image-timing-row" title="本次采集耗时，包含等待、重试和图片处理；重试任务后重新计时"><span>采集耗时</span><span class="download-timer" :class="{ 'is-running': imageIsDownloading(asset) }">{{ imageElapsedLabel(asset) }}</span></div>
              <div v-if="asset.errorMessage" class="task-image-card-copy"><small class="task-image-error" :title="asset.errorMessage">{{ asset.errorMessage }}</small></div>
            </article>
            <el-empty v-if="!assets.length" class="task-image-empty" :description="['RUNNING', 'QUEUED'].includes(activeJob.status) ? '正在等待解析图片地址' : '没有解析出的图片记录，请查看图片页清单中的原因'" />
          </div>
          <el-pagination v-if="['DOWNLOAD', 'REVIEW'].includes(activeJob.phase) && assetTotal > assetPageSize" :current-page="assetPage + 1" :page-size="assetPageSize" :total="assetTotal" layout="prev, pager, next, total" @current-change="changeAssetPage" />
          </el-tab-pane>
          <el-tab-pane label="图片页清单" name="pages">
          <div class="card-heading page-heading"><div><h3>图片页清单</h3><p>扫描发现的页面可在待采集页中创建独立任务。</p></div><el-space v-if="activeJob.phase === 'AWAITING_CONFIRMATION'" wrap><el-button size="small" @click="setCurrentPagesIncluded(true)">保留本页</el-button><el-button size="small" @click="setCurrentPagesIncluded(false)">排除本页</el-button></el-space></div>
          <el-input v-model="pageQuery" class="page-search" clearable placeholder="搜索图片页名称或 URL" :prefix-icon="Search" @keyup.enter="searchPages" @clear="searchPages"><template #append><el-button @click="searchPages">搜索</el-button></template></el-input>
          <el-table :data="pages" table-layout="fixed" empty-text="当前任务暂无图片页记录">
            <el-table-column v-if="activeJob.phase === 'AWAITING_CONFIRMATION'" label="保留" width="72" align="center"><template #default="{ row }"><el-checkbox :model-value="row.included" @change="onPageIncludedChange(row, $event)" /></template></el-table-column>
            <el-table-column label="图片页名称 / URL" min-width="360" show-overflow-tooltip><template #default="{ row }"><span :class="{ excluded: !row.included }">{{ row.name || row.url }}</span><small v-if="row.name" class="source-page-url">{{ row.url }}</small></template></el-table-column>
          <el-table-column label="状态" width="110"><template #default="{ row }"><el-tag size="small" :type="row.status === 'FAILED' ? 'danger' : row.status === 'SUCCEEDED' ? 'success' : 'info'" effect="light" round>{{ row.status }}</el-tag></template></el-table-column>
          <el-table-column label="页面失败原因" prop="errorMessage" min-width="240" />
          <el-table-column label="过滤详情" width="150"><template #default="{ row }"><el-button v-if="filteredImageRows(row).length" link type="primary" @click="openFilteredImages(row)">查看 {{ filteredImageRows(row).length }} 个 URL</el-button><span v-else>—</span></template></el-table-column>
          <el-table-column label="采集结果" width="110"><template #default="{ row }"><el-button link type="primary" @click="viewPageAssets(row)">查看图片</el-button></template></el-table-column>
          </el-table>
          <el-pagination v-if="pageTotal > pagePageSize" class="pagination" layout="prev, pager, next, total" :current-page="pagePage + 1" :page-size="pagePageSize" :total="pageTotal" @current-change="changePageListPage" />
          </el-tab-pane>
          </el-tabs>
        </template>
        <el-empty v-else description="从左侧选择一个任务查看详情" :image-size="92" />
      </el-card>
    </el-drawer>
    <CrawlTaskGallery v-if="taskGalleryJobId && showCrawlerImages" :key="taskGalleryJobId" :job-id="taskGalleryJobId" :album-id="targetAlbumId" :tag-ids="targetTagIds" :pending-ids="pendingImportAssetIds" @close="taskGalleryJobId = null" @submitted="taskGallerySubmitted" />
    <Teleport to="body">
      <Transition name="collection-preview">
        <div v-if="showCrawlerImages && previewViewerVisible" class="collection-preview-overlay" @click.self="closePreviewViewer">
          <section class="collection-preview-dialog" role="dialog" aria-modal="true" aria-label="图片预览">
            <header class="collection-preview-header">
              <div class="collection-preview-heading">
                <span>采集页</span>
                <strong :title="previewViewerSourcePageName">{{ previewViewerSourcePageName }}</strong>
                <small :title="previewViewerAsset?.originalFilename || ''">{{ previewViewerAsset?.originalFilename || '图片预览' }}</small>
              </div>
              <el-button v-if="activeTab === 'review' && !taskDrawerVisible" :disabled="!!busy || !!previewViewerAction" @click="openTaskGallery">查看当前任务图片</el-button>
              <span>{{ previewViewerIndex + 1 }} / {{ assetTotal }}</span>
              <el-button class="collection-preview-close" circle :icon="Close" aria-label="关闭预览" @click="closePreviewViewer" />
            </header>
            <div class="collection-preview-stage">
              <el-button class="collection-preview-nav collection-preview-previous" circle :icon="ArrowLeft" aria-label="上一张" :disabled="previewViewerIndex <= 0 || previewViewerLoading" @click="stepPreviewViewer(-1)" />
              <div class="collection-preview-image-wrap">
                <img v-if="previewViewerUrl" :src="previewViewerUrl" :alt="previewViewerAsset?.originalFilename || '采集图片预览'" />
                <span v-else>{{ previewViewerLoading ? '正在加载原图…' : '图片预览不可用' }}</span>
              </div>
              <el-button class="collection-preview-nav collection-preview-next" circle :icon="ArrowRight" aria-label="下一张" :disabled="previewViewerIndex + 1 >= assetTotal || previewViewerLoading" @click="stepPreviewViewer(1)" />
            </div>
            <nav v-if="activeTab === 'review' && !taskDrawerVisible" ref="previewFilmstrip" class="preview-filmstrip" aria-label="相邻图片缩略图">
              <TransitionGroup name="filmstrip" tag="div" class="preview-filmstrip-track">
                <button v-for="item in previewNearbyImages" :key="item.asset.id" type="button" class="preview-filmstrip-item" :class="{ active: item.index === previewViewerIndex }" :aria-current="item.index === previewViewerIndex ? 'true' : undefined" :aria-label="'预览第 ' + (item.index + 1) + ' 张图片'" :disabled="Boolean(previewViewerAction) || Boolean(busy)" @click="selectPreviewThumbnail(item.index)">
                  <img v-if="previewImages[item.asset.id]" :src="previewImages[item.asset.id]" alt="" />
                  <span v-else class="preview-filmstrip-placeholder">{{ item.index + 1 }}</span>
                  <span class="preview-filmstrip-number">{{ item.index + 1 }}</span>
                </button>
              </TransitionGroup>
            </nav>
            <footer class="collection-preview-footer">
              <div class="collection-preview-meta">
                <span>{{ imageTypeLabel(previewViewerAsset) }}</span>
                <span>{{ previewViewerAsset?.width && previewViewerAsset?.height ? `${previewViewerAsset.width} × ${previewViewerAsset.height}` : '未知尺寸' }}</span>
                <span>{{ previewViewerAsset?.fileSize ? formatBytes(previewViewerAsset.fileSize) : '未知大小' }}</span>
              </div>
              <div v-if="activeTab === 'review' && !taskDrawerVisible && previewViewerAsset?.status === 'DOWNLOADED'" class="collection-preview-actions">
                <el-button size="small" :loading="previewViewerAction === 'delete-ignore'" :disabled="Boolean(previewViewerAction) || busy === 'import' || pendingImportAssetIds.has(previewViewerAsset.id)" @click="deletePreviewAsset(true)">删除并忽略 (F)</el-button>
                <el-button size="small" :loading="previewViewerAction === 'delete'" :disabled="Boolean(previewViewerAction) || busy === 'import' || pendingImportAssetIds.has(previewViewerAsset.id)" @click="deletePreviewAsset(false)">删除 (D)</el-button>
                <el-button size="small" :loading="previewViewerAction === 'skip'" :disabled="Boolean(previewViewerAction) || busy === 'import' || pendingImportAssetIds.has(previewViewerAsset.id)" @click="skipPreviewAsset">以后跳过 (S)</el-button>
                <el-button type="primary" size="small" :loading="previewViewerAction === 'import' || busy === 'import'" :disabled="Boolean(previewViewerAction) || busy === 'import' || pendingImportAssetIds.has(previewViewerAsset.id)" @click="importPreviewAsset">{{ previewViewerAction === 'import' ? '正在提交…' : pendingImportAssetIds.has(previewViewerAsset.id) ? '后台入库中…' : '入库 (A)' }}</el-button>
              </div>
            </footer>
          </section>
        </div>
      </Transition>
    </Teleport>
    <el-dialog v-model="filteredImagesDialogVisible" append-to-body width="min(1000px, calc(100vw - 28px))" class="crawler-controls filtered-images-dialog">
      <template #header><div class="dialog-heading"><span class="dialog-icon"><el-icon><Warning /></el-icon></span><div><h2>图片过滤详情</h2><p>{{ selectedFilteredPage?.name || selectedFilteredPage?.url }}</p></div></div></template>
      <el-table :data="filteredImageRows(selectedFilteredPage)" max-height="65vh" table-layout="fixed">
        <el-table-column label="图片 URL" min-width="420"><template #default="{ row }"><div class="filtered-image-url">{{ row.url }}</div></template></el-table-column>
        <el-table-column label="过滤原因" min-width="300"><template #default="{ row }"><span class="filtered-image-reason">{{ row.reason }}</span></template></el-table-column>
      </el-table>
    </el-dialog>
  </main>
</template>

<style scoped>
.preview-filmstrip{position:relative;flex-shrink:0;overflow-x:auto;overflow-y:hidden;padding:10px 0;background:rgba(0,0,0,.25);scrollbar-width:none;-ms-overflow-style:none}.preview-filmstrip::-webkit-scrollbar{display:none;width:0;height:0}.preview-filmstrip-track{display:flex;align-items:center;gap:8px;width:max-content;padding:0 calc(50vw - 45px)}.preview-filmstrip-item{position:relative;flex:0 0 64px;width:64px;height:52px;padding:0;border:2px solid transparent;border-radius:7px;overflow:hidden;background:#252525;cursor:pointer;opacity:.55;transition:opacity .2s,border-color .2s,transform .2s}.preview-filmstrip-item.active{opacity:1;border-color:#fff;box-shadow:0 0 0 2px var(--accent);transform:scale(1.06)}.preview-filmstrip-item:focus-visible{outline:2px solid var(--accent);outline-offset:2px}.preview-filmstrip-item img{width:100%;height:100%;object-fit:cover}.preview-filmstrip-placeholder{display:grid;place-items:center;height:100%;color:#aaa}.preview-filmstrip-number{position:absolute;bottom:1px;right:3px;color:white;font-size:9px;text-shadow:0 1px 3px black}.filmstrip-move{transition:transform .25s ease}.filmstrip-enter-active,.filmstrip-leave-active{transition:opacity .2s}.filmstrip-enter-from,.filmstrip-leave-to{opacity:0}@media(prefers-reduced-motion:reduce){.filmstrip-move,.preview-filmstrip-item{transition:none}}

.skip-results{min-height:240px;margin-top:20px}.skip-card-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(min(100%,240px),1fr));gap:16px}.skip-image-card{min-width:0;overflow:hidden;border:1px solid var(--separator);border-radius:14px;background:var(--bg-secondary)}.skip-card-image{display:block;width:100%;height:190px;background:var(--bg-card)}.skip-image-placeholder{display:grid;place-items:center;width:100%;height:190px;color:var(--text-tertiary);font-size:12px}.skip-card-copy{display:grid;gap:12px;padding:16px;min-width:0}.skip-card-copy p{margin:0;color:var(--text-secondary);font-size:12px;overflow-wrap:anywhere}.skip-card-url{display:block;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.skip-card-source{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.skip-card-meta{display:flex;align-items:center;justify-content:space-between;gap:8px}.skip-card-meta time{font-size:11px;color:var(--text-tertiary)}

.source-page-url{display:block;color:var(--text-secondary);font-size:12px}

.task-list-panel{padding:24px;min-width:0}.task-list-filters{margin:0 0 20px}.task-list-filters .el-select{width:180px}.task-list-filters .task-page-search{width:280px}.workspace-switcher{overflow-x:auto}.workspace-switcher :deep(.el-segmented){min-width:920px}

.crawler-page{display:grid;gap:18px;padding:28px 30px 112px;color:var(--text-primary)}
.crawler-hero{display:flex;align-items:flex-end;justify-content:space-between;gap:24px;padding:5px 2px 8px}.crawler-hero h1{margin:2px 0 0;font-family:'Iowan Old Style','Songti SC',serif;font-size:34px;letter-spacing:-.025em}.crawler-hero .subtitle{margin:7px 0 0;color:var(--text-secondary);font-size:13px}.eyebrow{margin:0;color:var(--accent);font-size:10px;font-weight:800;letter-spacing:.17em}.crawler-tabs{position:relative;display:grid;grid-template-columns:repeat(4,1fr);padding:4px;border:1px solid var(--separator);border-radius:15px;background:var(--bg-secondary);isolation:isolate}.crawler-tab-indicator{position:absolute;top:4px;bottom:4px;left:4px;z-index:-1;width:calc((100% - 8px)/4)!important;border:1px solid var(--separator);border-radius:11px;background:var(--bg-card);box-shadow:0 5px 15px rgba(0,0,0,.09);transition:transform .28s cubic-bezier(.2,.8,.2,1)}.crawler-segment{display:flex;align-items:center;justify-content:center;gap:7px;padding:10px 12px;border:0;background:transparent;color:var(--text-secondary);cursor:pointer}.crawler-segment.active{color:var(--accent);font-weight:700}.crawler-segment b{min-width:21px;padding:2px 6px;border-radius:999px;background:color-mix(in srgb,var(--accent) 13%,transparent);font-size:10px}.crawler-segment:focus-visible{outline:2px solid var(--accent);outline-offset:-2px;border-radius:11px}
.panel{padding:24px;border:1px solid var(--separator);border-radius:22px;background:var(--bg-card);box-shadow:0 16px 42px rgba(0,0,0,.08)}.section-heading,.review-panel>header{display:flex;align-items:flex-start;justify-content:space-between;gap:18px;margin-bottom:20px}.section-heading h2,.review-panel>header h2{margin:2px 0 0;font-family:'Iowan Old Style','Songti SC',serif;font-size:23px}.section-heading p:not(.eyebrow),.review-panel>header p{margin:5px 0 0;color:var(--text-secondary);font-size:12px}.metric-grid{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:14px}.metric-card{display:grid;grid-template-columns:auto 1fr;align-items:center;gap:12px;padding:18px;border:1px solid var(--separator);border-radius:17px;background:var(--bg-secondary)}.metric-icon{display:grid;width:42px;height:42px;place-items:center;border-radius:13px;background:color-mix(in srgb,var(--accent) 13%,transparent);color:var(--accent);font-size:20px}.metric-card strong{font-size:25px;line-height:1}.metric-card p{margin:5px 0 0;color:var(--text-secondary);font-size:11px}.metric-card small{grid-column:1/-1;color:var(--text-tertiary);font-size:10px}.pipeline-strip{display:flex;align-items:center;justify-content:space-between;gap:10px;margin:20px 0 27px;padding:16px;border:1px solid var(--separator);border-radius:17px;background:linear-gradient(120deg,color-mix(in srgb,var(--accent) 8%,var(--bg-secondary)),var(--bg-secondary))}.pipeline-strip article{display:flex;min-width:0;align-items:center;gap:10px}.pipeline-strip article>b{display:grid;flex:0 0 30px;height:30px;place-items:center;border-radius:10px;background:var(--bg-card);color:var(--accent);font-size:10px}.pipeline-strip article div{display:grid;gap:3px}.pipeline-strip article strong{font-size:12px}.pipeline-strip article small{color:var(--text-tertiary);font-size:9px}.pipeline-strip>i{color:var(--text-tertiary);font-style:normal}.task-name{display:grid;gap:4px}.task-name strong{font-size:12px}.task-name p{margin:0;color:var(--text-tertiary);font-size:10px}
.site-layout,.rule-layout,.task-layout{display:grid;grid-template-columns:260px minmax(0,1fr);gap:22px}.rule-layout{grid-template-columns:minmax(0,1fr) 260px}.fields{display:grid;gap:12px}.two{display:grid;grid-template-columns:1fr 1fr;align-items:center;gap:11px}.sites,.rules,.jobs{display:grid;align-content:start;gap:8px;max-height:420px;overflow:auto}.sites button,.rules button,.jobs button{display:grid;gap:5px;padding:11px;border:1px solid var(--separator);border-radius:13px;background:var(--bg-secondary);color:var(--text-primary);text-align:left;cursor:pointer;transition:border-color .18s ease,background .18s ease}.sites button.active,.rules button.active,.jobs button.active{border-color:var(--accent);background:color-mix(in srgb,var(--accent) 10%,var(--bg-secondary))}.sites button{grid-template-columns:38px minmax(0,1fr);align-items:center}.site-mark{display:grid;width:38px;height:38px;place-items:center;border-radius:12px;background:color-mix(in srgb,var(--accent) 14%,transparent);color:var(--accent);font-size:16px;font-weight:800}.sites button>span:last-child,.jobs button>span{display:grid;min-width:0;gap:4px}.sites small,.rules small,.jobs small{overflow:hidden;color:var(--text-tertiary);font-size:10px;text-overflow:ellipsis;white-space:nowrap}.rules>strong{margin-bottom:4px;font-size:12px}.rule-name{display:flex;align-items:center;justify-content:space-between;gap:8px}.form-block-title{display:flex;align-items:center;gap:10px;margin-top:4px;padding-top:4px}.form-block-title>b{display:grid;width:31px;height:31px;place-items:center;border-radius:10px;background:color-mix(in srgb,var(--accent) 12%,transparent);color:var(--accent);font-size:10px}.form-block-title>div{display:grid;gap:2px}.form-block-title strong{font-size:12px}.form-block-title small{color:var(--text-tertiary);font-size:10px}.limits{display:grid;grid-template-columns:repeat(3,1fr);gap:11px}.limits label{display:grid;gap:6px;color:var(--text-secondary);font-size:10px}.limits :deep(.el-input-number){width:100%}.actions,.task-actions{display:flex;flex-wrap:wrap;justify-content:flex-end;gap:8px}.rule-block{margin-top:4px;padding-top:13px;border-top:1px solid var(--separator)}.rule-block strong{display:block;margin-top:4px;font-size:13px}.limit-field{display:flex;align-items:center;gap:8px;color:var(--text-secondary);font-size:10px}.preview-list,.page-list{display:grid;gap:7px;max-height:240px;margin-top:16px;overflow:auto}.preview-list{padding:13px;border-radius:13px;background:var(--bg-secondary)}.preview-list strong{font-size:11px}.preview-list a,.page-list>div{overflow:hidden;color:var(--text-secondary);font-size:10px;text-overflow:ellipsis;white-space:nowrap}.page-list>div{display:flex;align-items:center;gap:7px;padding:7px 3px;border-bottom:1px solid var(--separator)}.page-list span.excluded{text-decoration:line-through;opacity:.55}
.site-dialog-form{padding:0 2px 8px}
.preset-alert{margin-bottom:16px}
.skip-workspace{min-width:0}.page-result-grid{max-height:65vh;overflow:auto;padding:2px}
.task-summary{display:flex;align-items:flex-start;justify-content:space-between;margin-bottom:14px}.task-summary h3{margin:3px 0 0;font-size:18px}.stats{display:grid;grid-template-columns:repeat(6,1fr);gap:8px;margin:16px 0}.stats span{display:grid;gap:4px;padding:10px;border-radius:11px;background:var(--bg-secondary);color:var(--text-secondary);font-size:9px}.stats b{color:var(--text-primary);font-size:16px}.task-actions{justify-content:flex-start;margin:14px 0}.page-toolbar{display:grid;grid-template-columns:minmax(220px,1fr) auto;gap:10px;margin-top:16px}.page-pagination,.asset-pagination{justify-content:center;margin-top:18px}.review-heading :deep(.el-select){width:min(320px,40vw)}.status-filter{width:130px}.similarity-bar{display:grid;grid-template-columns:auto minmax(220px,1fr) auto auto;align-items:center;gap:12px;margin-bottom:14px;padding:11px 13px;border-radius:13px;background:var(--bg-secondary);color:var(--text-secondary);font-size:10px}.organize-bar{display:grid;grid-template-columns:minmax(180px,1fr) auto minmax(160px,.5fr) minmax(180px,.7fr);gap:8px;margin-bottom:14px}.import-batch{margin:0 0 14px;padding:13px;border-radius:13px;background:var(--bg-secondary);color:var(--text-secondary)}.import-toolbar{margin-top:10px}.import-items{display:grid;gap:7px;max-height:210px;margin-top:10px;overflow:auto}.import-items>div{display:flex;align-items:center;gap:8px;color:var(--text-secondary);font-size:10px}.import-error{color:var(--danger,#f56c6c)}
.asset-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(180px,1fr));gap:12px}.asset-grid article{position:relative;overflow:hidden;border:2px solid transparent;border-radius:15px;background:var(--bg-secondary);cursor:pointer}.asset-grid article.selected{border-color:var(--accent)}.asset-grid article.duplicate::after,.asset-grid article.similar::before{position:absolute;top:8px;z-index:1;padding:3px 6px;border-radius:8px;color:white;font-size:9px}.asset-grid article.duplicate::after{right:8px;background:#ff9f0a;content:'重复'}.asset-grid article.similar::before{left:8px;background:#6366f1;content:'相似'}.asset-grid img,.placeholder{width:100%;height:145px;object-fit:cover}.placeholder{display:grid;place-items:center;color:var(--text-tertiary)}.asset-copy{display:grid;gap:5px;padding:10px}.asset-copy strong,.asset-copy small{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.asset-copy strong{font-size:12px}.asset-copy small{color:var(--text-secondary);font-size:10px}details{margin-top:18px;color:var(--text-secondary)}.deleted-list{display:flex;flex-wrap:wrap;gap:9px;margin-top:10px}.deleted-list span{padding:6px 9px;border-radius:9px;background:var(--bg-secondary);font-size:10px}
@media(max-width:1050px){.metric-grid{grid-template-columns:repeat(2,1fr)}.pipeline-strip>i{display:none}.pipeline-strip{display:grid;grid-template-columns:repeat(2,1fr)}.stats{grid-template-columns:repeat(3,1fr)}}
@media(max-width:760px){.crawler-page{padding:16px 14px 92px}.crawler-hero,.section-heading,.review-panel>header{display:grid}.crawler-hero h1{font-size:28px}.crawler-tabs{overflow-x:auto;grid-template-columns:repeat(4,minmax(130px,1fr))}.crawler-tab-indicator{display:none}.crawler-segment.active{border-radius:10px;background:var(--bg-card)}.metric-grid,.pipeline-strip,.site-layout,.rule-layout,.task-layout,.two,.page-toolbar,.organize-bar,.limits{grid-template-columns:1fr}.actions{justify-content:flex-start}.similarity-bar{grid-template-columns:1fr}.similarity-bar small{grid-column:1}.review-heading :deep(.el-select){width:100%}}
@media(prefers-reduced-motion:reduce){.crawler-tab-indicator{transition:none}}
</style>
<style scoped>
.review-asset-card { content-visibility: auto; contain-intrinsic-block-size: auto 150px; }
.asset-preview .review-thumbnail { display: block; width: 100%; height: 100%; object-fit: cover; }
.asset-grid article.is-importing { cursor: progress; opacity: .62; }
</style>
<style scoped src="../assets/crawler-view.css"></style>
