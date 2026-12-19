import http from './http'

export type ModelName = 'clip' | 'clip_large' | 'insightface' | 'yolo' | 'blip' | 'blip_base' | 'ocr' | 'translation' | 'qwen_caption' | 'qwen_abliterated' | 'gemma_caption'
export type ModelDevice = 'auto' | 'cpu' | 'gpu'

export interface ModelStatus {
  name: ModelName
  enabled: boolean
  device?: ModelDevice
  path: string
  exists: boolean
  loaded: boolean
  error: string | null
}

export interface ModelOverview {
  idleReleaseMinutes: number
  root: string
  offline: boolean
  models: ModelStatus[]
}

export interface ModelFile {
  name: string
  path: string
  directory: boolean
  size: number | null
}

// Model catalog types
export interface ModelCatalogItem {
  key: string
  label: string
  defaultModel: string
  category: string
  modelName: ModelName | ''
}

export interface OnlineModel {
  id: string
  name: string
  typeKey: string
  typeLabel: string
  modelName: ModelName
  installedArtifact: string
  version: string
  size: number
  device: string
  precision: string
  performance: string
  source: string
  url: string
}

export type DownloadStatus = 'PENDING' | 'DOWNLOADING' | 'PAUSED' | 'COMPLETED' | 'FAILED' | 'CANCELLED' | 'INSTALLING' | 'INSTALLED'

export interface DownloadTask {
  taskId: string
  modelId: string
  modelName: string
  typeKey: string
  installedPath?: string | null
  url: string
  totalSize: number
  downloadedSize: number
  progress: number
  status: DownloadStatus
  errorMessage: string | null
  activeNode?: string | null
  nodeEvents?: { node: string; status: 'SELECTING' | 'SELECTED' | 'FAILED'; message: string | null }[]
  startTime: string | null
  endTime: string | null
}

export interface CrawlerExecutorOptions {
  description: string
  siteId: number | null
  frozen: boolean
  selectionStrategy: 'ORDERED' | 'RANDOM'
  ordinaryProxies: { proxyId: number; cooldownSeconds: number | null }[]
  defaultProxyCooldownSeconds: number
  failureThreshold: number
  maxImageNodeSwitches: number
  manualNode: string | null
  failover: boolean
  rotationSeconds: number
  rotationPages: number
  rotationImages: number
  rotationTasks: number
  nodeGroupId: number | null
}
export interface CrawlerExecutorRequest {
  name: string
  enabled: boolean
  proxyMode: 'DEFAULT' | 'DIRECT' | 'SELECTED' | 'MIHOMO'
  proxyId: number | null
  proxyGroup: string
  nodes: string[]
  switchMode: 'MANUAL' | 'FAILOVER' | 'REQUESTS' | 'TIME' | 'PAGE' | 'IMAGE' | 'TASK'
  rotateAfterRequests: number
  cooldownSeconds: number
  options: CrawlerExecutorOptions
}
export interface ExecutorSwitchEvent { time: string; from: string | null; to: string | null; success: boolean; reason: string }
export interface ExecutorProxyState { key: string; name: string; available: boolean; failures: number; coolingUntil: string | null; reason: string | null }
export interface CrawlerExecutor extends CrawlerExecutorRequest {
  id: number
  activeJobId: number | null
  currentNode: string | null
  completedRequests: number
  lastError: string | null
  cooldowns: Record<string, string>
  activeMillis: number
  completedPages: number
  completedImages: number
  completedTasks: number
  proxyStates: ExecutorProxyState[]
  events: ExecutorSwitchEvent[]
  waitingJobId: number | null
}
export interface MihomoNodeGroupRequest { name: string; controlGroup: string; host: string; port: number; nodes: string[] }
export interface MihomoNodeGroup extends MihomoNodeGroupRequest { id: number; proxyId: number }
export interface CrawlerExecutionLog {
  id: number; jobId: number; jobName: string | null; siteName: string | null; phase: string | null; executorName: string; proxyName: string | null; proxyNode: string | null;
  url: string; failed: boolean; attempts: number; durationMillis: number; description: string; createdAt: string
}
export interface MihomoProxyNode { type: string; all?: string[]; now?: string; alive?: boolean; history?: { time: string; delay: number }[] }
export interface CrawlerProxy {
  id: number
  name: string
  host: string
  port: number
  username: string | null
  hasPassword: boolean
  enabled: boolean
  priority: number
  proxyType: 'HTTP' | 'MIHOMO'
  controllerUrl: string | null
  secretConfigured: boolean
}

export interface CrawlerSettings {
  taskAutoRetryEnabled: boolean
  taskRetryIntervalSeconds: number
  taskMaxRetries: number
  directFallback: boolean
  connectTimeoutSeconds: number
  requestTimeoutSeconds: number
  imageDownloadTimeoutSeconds: number
  minRequestIntervalMillis: number
  maxRetries: number
  retryBaseDelayMillis: number
  scanTaskDefaultPriority: number
  collectionTaskDefaultPriority: number
  proxies: CrawlerProxy[]
}

export interface CrawlerProxyRequest {
  name: string
  host: string
  port: number
  username: string
  password: string
  clearPassword: boolean
  proxyType: 'HTTP' | 'MIHOMO'
  controllerUrl: string
  secret: string
  clearSecret: boolean
  enabled: boolean
}

export const settingApi = {
  getAll() {
    return http.get<Record<string, string>>('/settings')
  },

  update(settings: Record<string, string>) {
    return http.put('/settings', settings)
  },

  // Local model management
  getModels() {
    return http.get<ModelOverview>('/settings/models')
  },

  setIdleRelease(minutes: number) {
    return http.put<ModelOverview>('/settings/models/idle-release', { minutes })
  },

  releaseGpu() {
    return http.post<ModelOverview & { busy: boolean; released: number }>('/settings/models/release-gpu')
  },

  browseModels(directory = '') {
    return http.get<ModelFile[]>('/settings/models/files', { params: { directory } })
  },

  configureModel(name: ModelName, path: string, enabled: boolean, device: ModelDevice) {
    return http.put<ModelStatus>(`/settings/models/${name}`, { path, enabled, device })
  },

  reloadModel(name: ModelName) {
    return http.post<ModelStatus>(`/settings/models/${name}/reload`)
  },

  uploadModel(directory: string, file: File) {
    const form = new FormData()
    form.append('file', file)
    return http.post<ModelFile>('/settings/models/upload', form, {
      params: { directory },
      timeout: 0,
    })
  },

  // Model catalog
  getModelCatalog() {
    return http.get<ModelCatalogItem[]>('/settings/models/catalog')
  },

  getOnlineModels() {
    return http.get<OnlineModel[]>('/settings/models/online')
  },

  getModelDownloadProxy() {
    return http.get<{ proxyId: number | null; nodeGroupId: number | null; node: string | null; options: { id: number; name: string; type: string; host: string; port: number }[] }>('/settings/models/download-proxy')
  },

  setModelDownloadProxy(proxyId: number | null, nodeGroupId: number | null, node: string | null) {
    return http.put<void>('/settings/models/download-proxy', { proxyId, nodeGroupId, node })
  },

  // Model download management
  startDownload(modelId: string) {
    return http.post<DownloadTask>('/settings/models/download', { modelId })
  },

  getAllDownloads() {
    return http.get<Record<string, DownloadTask>>('/settings/models/downloads')
  },

  getDownload(taskId: string) {
    return http.get<DownloadTask>(`/settings/models/downloads/${taskId}`)
  },

  pauseDownload(taskId: string) {
    return http.post<DownloadTask>(`/settings/models/downloads/${taskId}/pause`)
  },

  resumeDownload(taskId: string) {
    return http.post<DownloadTask>(`/settings/models/downloads/${taskId}/resume`)
  },

  cancelDownload(taskId: string) {
    return http.post<DownloadTask>(`/settings/models/downloads/${taskId}/cancel`)
  },

  retryDownload(taskId: string) {
    return http.post<DownloadTask>(`/settings/models/downloads/${taskId}/retry`)
  },

  setCurrentModel(taskId: string) {
    return http.post<DownloadTask>(`/settings/models/downloads/${taskId}/set-current`)
  },

  // System info & storage
  getStorageInfo() {
    return http.get<Record<string, unknown>>('/settings/storage')
  },

  getSystemInfo() {
    return http.get<Record<string, unknown>>('/settings/system-info')
  },

  getMihomoGroups(id: number) { return http.get<MihomoNodeGroup[]>(`/settings/crawler/proxies/${id}/groups`) },
  saveMihomoGroup(proxyId: number, id: number | null, group: MihomoNodeGroupRequest) {
    return id == null ? http.post<MihomoNodeGroup>(`/settings/crawler/proxies/${proxyId}/groups`, group)
      : http.put<MihomoNodeGroup>(`/settings/crawler/proxies/${proxyId}/groups/${id}`, group)
  },
  deleteMihomoGroup(proxyId: number, id: number) { return http.delete(`/settings/crawler/proxies/${proxyId}/groups/${id}`) },
  freezeCrawlerExecutor(id: number, frozen: boolean) { return http.put<CrawlerExecutor>(`/settings/crawler/executors/${id}/freeze`, { frozen }) },
  unbindCrawlerExecutor(id: number) { return http.post<CrawlerExecutor>(`/settings/crawler/executors/${id}/unbind`) },
  getCrawlerExecutorLogs(id: number, page: number, failedOnly: boolean) {
    return http.get<{ content: CrawlerExecutionLog[]; totalElements: number }>(`/settings/crawler/executors/${id}/logs`, { params: { page, failedOnly } })
  },
  getCrawlerExecutors() { return http.get<CrawlerExecutor[]>('/settings/crawler/executors') },
  saveCrawlerExecutor(id: number | null, request: CrawlerExecutorRequest) {
    return id == null ? http.post<CrawlerExecutor>('/settings/crawler/executors', request)
      : http.put<CrawlerExecutor>(`/settings/crawler/executors/${id}`, request)
  },
  deleteCrawlerExecutor(id: number) { return http.delete(`/settings/crawler/executors/${id}`) },
  previewCrawlerProxy(proxy: CrawlerProxyRequest, id: number | null) {
    return http.post<{ controllerOk: boolean | null; proxyOk: boolean; message: string }>(
      '/settings/crawler/proxies/test', proxy, { params: id == null ? {} : { id }, timeout: 30000 })
  },
  testCrawlerProxy(id: number) { return http.post<{ controllerOk: boolean | null; proxyOk: boolean; message: string }>(`/settings/crawler/proxies/${id}/test`, {}, { timeout: 30000 }) },
  getMihomoNodes(id: number) { return http.get<{ proxies: Record<string, MihomoProxyNode> }>(`/settings/crawler/proxies/${id}/nodes`) },
  testMihomoNode(id: number, node: string) { return http.post<{ delay: number }>(`/settings/crawler/proxies/${id}/delay`, { node }) },

  getCrawlerSettings() {
    return http.get<CrawlerSettings>('/settings/crawler')
  },

  updateCrawlerSettings(settings: Omit<CrawlerSettings, 'proxies'>) {
    return http.put<CrawlerSettings>('/settings/crawler', settings)
  },

  createCrawlerProxy(proxy: CrawlerProxyRequest) {
    return http.post<CrawlerProxy>('/settings/crawler/proxies', proxy)
  },

  updateCrawlerProxy(id: number, proxy: CrawlerProxyRequest) {
    return http.put<CrawlerProxy>(`/settings/crawler/proxies/${id}`, proxy)
  },

  reorderCrawlerProxies(ids: number[]) {
    return http.put<CrawlerProxy[]>('/settings/crawler/proxies/order', ids)
  },

  deleteCrawlerProxy(id: number) {
    return http.delete(`/settings/crawler/proxies/${id}`)
  },
}
