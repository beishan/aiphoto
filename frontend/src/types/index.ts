export interface Photo {
  id: number
  filePath: string
  exifDate: string | null
  gpsLat: number | null
  gpsLng: number | null
  rating: number | null
  note: string | null
  aiCaption: string | null
  aiCaptionZh?: string | null
  baseCaption?: string | null
  baseCaptionZh?: string | null
  detailedCaption?: string | null
  detailedCaptionAbliterated?: string | null
  detailedCaptionGemma?: string | null
  ocrText?: string | null
  completedAiIndexes?: number | null
  width: number | null
  height: number | null
  fileSize: number | null
  mediaType: 'PHOTO' | 'VIDEO' | 'GIF' | 'RAW'
  favorite: boolean
  likeCount?: number
  inTimeline: boolean
  originalFilename: string | null
  thumbnailUrl: string | null
  originalUrl: string | null
  tags: string[]
  sourceFolderId: number | null
  createdAt: string
  deletedAt: string | null
}

export interface Tag {
  id: number
  name: string
  color: string | null
  type: string
  category: string | null
  description: string | null
  sortOrder: number
  photoCount: number
  confidence: number | null
  source: string | null
  createdAt: string
}

export interface PhotoDetail extends Omit<Photo, 'tags'> {
  gemmaSummary?: string | null
  gemmaBehavior?: string | null
  gemmaDescription?: string | null
  gemmaParseStatus?: string | null
  faceCount: number
  fileHashMd5: string | null
  fileHashPhash: string | null
  tags: Tag[]
  people: Person[]
  sourceFolderName: string | null
}

export interface Album {
  id: number
  name: string
  description: string | null
  type: 'VIRTUAL' | 'DIRECTORY' | 'TRAINING' | 'BABY'
  coverPhotoId: number | null
  coverPhotoUrl: string | null
  shared: boolean
  birthDate: string | null
  photoCount: number
  createdAt: string
}

export interface Category {
  id: number
  name: string
  icon: string | null
  color: string | null
  isSystem: boolean
  coverPhotoId: number | null
  coverPhotoUrl: string | null
  photoCount: number
  trained: boolean
  createdAt: string
}

export interface Person {
  id: number
  name: string | null
  coverFaceId: number | null
  coverPhotoUrl: string | null
  photoCount: number
  firstSeen: string | null
  lastSeen: string | null
}

export interface User {
  id: number
  username: string
  role: string
  avatar: string | null
  nickname: string | null
  mood: string | null
  birthDate: string | null
  crawlerShowImages: boolean
  hideImages?: boolean
  photoPreferences: string | null
  notes: string | null
  theme: 'dark' | 'light' | 'macos26' | null
  dockConfig: import('@/utils/themeAppearance').DockConfig | null
  enabled: boolean
  createdAt: string
  lastLoginAt: string | null
}

export interface LoginResponse {
  token: string
  user: User
}

export interface TaskProgress {
  taskId: number
  type: string
  status: string
  progress: number
  message: string
}

export interface PageResponse<T> {
  content: T[]
  totalElements: number
  totalPages: number
  size: number
  number: number
}

export interface TimelineData {
  [year: number]: {
    [month: number]: Photo[]
  }
}

export interface ScanFolder {
  id: number
  name: string
  path: string
  description: string | null
  storageMode: 'COPY' | 'LINK'
  scanStatus: 'IDLE' | 'SCANNING' | 'COMPLETED' | 'ERROR'
  lastScanAt: string | null
  photoCount: number
  videoCount: number
  fileCount: number
  scanProgress: number
  enabled: boolean
  hidden: boolean
  errorMessage: string | null
  createdAt: string
}

export interface CrawlSite {
  discoveryUrls: string | null
  inspectionProxyMode: 'DEFAULT' | 'DIRECT' | 'SELECTED'
  inspectionProxyId: number | null
  id?: number
  name: string
  startUrl: string
  blockedHosts: string
  maxListPages: number
  maxDetailPages: number
  maxImages: number
  maxFileBytes: number
  minRequestIntervalMillis: number
  imageHostTimeoutThreshold: number
  scheduleEnabled: boolean
  dailyScanTime: string
  lastScheduledScanDate?: string | null
}

export interface CrawlRule {
  id?: number
  siteId: number
  name: string
  enabled: boolean
  detailSelector: string
  detailUrlIncludes: string
  detailUrlExcludes: string
  nextSelector: string
  imageSelector: string
  imageAttributes: string
  imageUrlIncludes: string
  imageUrlExcludes: string
  detailNextSelector: string
  maxPagesPerDetail: number
}

export interface CrawlJob {
  finishedAt?: string | null
  priority: number
  id: number
  scanPageId: number | null
  sourcePageId: number | null
  siteId: number
  ruleId: number
  name: string
  phase: 'DISCOVERY' | 'AWAITING_CONFIRMATION' | 'DOWNLOAD' | 'REVIEW'
  status: 'QUEUED' | 'RUNNING' | 'PAUSED' | 'COMPLETED' | 'PARTIAL' | 'FAILED' | 'CANCELLED'
  listProcessed: number
  pagesFound: number
  pagesProcessed: number
  imagesDownloaded: number
  imagesTotal?: number | null
  imagesProcessed?: number | null
  failCount: number
  attemptCount: number
  errorMessage: string | null
  createdAt: string
}

export interface CrawlPage {
  id: number
  jobId: number
  name: string | null
  url: string
  included: boolean
  status: 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'SKIPPED'
  errorMessage: string | null
  filteredImagesJson: string | null
}

export interface CrawlAsset {
  downloadStartedAtMillis?: number | null
  downloadDurationMillis?: number | null
  downloadElapsedMillis?: number | null
  id: number
  jobId: number
  sourcePageUrl: string
  normalizedUrl: string
  imageUrl: string
  originalFilename: string
  contentType: string
  fileHashMd5: string
  fileHashPhash: string | null
  fileSize: number
  width: number | null
  height: number | null
  status: 'PENDING' | 'RUNNING' | 'DOWNLOADED' | 'FAILED' | 'SKIPPED' | 'DELETED' | 'DUPLICATE' | 'IMPORTED'
  importedPhotoId: number | null
  note: string | null
  errorMessage: string | null
  exactDuplicateCount: number
  libraryDuplicate: boolean
  libraryTrashDuplicate: boolean
  similarityGroupId: number | null
  similarityCount: number
}

export interface CrawlImageSkip {
  id: number
  imageUrl: string
  normalizedUrl: string
  sourcePageUrl: string | null
  reason: string | null
  skipCount: number
  lastSkippedAt: string | null
  createdAt: string
}
