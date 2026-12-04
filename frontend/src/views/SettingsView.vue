<script setup lang="ts">
import { ref, onMounted, computed, watch, nextTick } from 'vue'
import { useSettingStore } from '@/stores/settingStore'
import { settingApi, type ModelFile, type ModelName, type ModelStatus, type ModelCatalogItem, type OnlineModel, type DownloadTask, type DownloadStatus } from '@/api/settingApi'
import { taskApi, type AiTask } from '@/api/taskApi'
import { photoApi } from '@/api/photoApi'
import { userApi } from '@/api/userApi'
import { tagApi } from '@/api/tagApi'
import { folderApi, type BrowseItem } from '@/api/folderApi'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Delete, FolderOpened, Key, Lock, Plus, Unlock, UserFilled } from '@element-plus/icons-vue'
import type { User, Tag, ScanFolder } from '@/types'
import DisplaySettingsPanel from '@/components/DisplaySettingsPanel.vue'
import PersonalSettingsPanel from '@/components/PersonalSettingsPanel.vue'
import ThemeSettingsPanel from '@/components/ThemeSettingsPanel.vue'
import SiteFaviconSettingsPanel from '@/components/SiteFaviconSettingsPanel.vue'
import CrawlerDisplaySettingsPanel from '@/components/CrawlerDisplaySettingsPanel.vue'
import CrawlerSettingsPanel from '@/components/CrawlerSettingsPanel.vue'
import SystemMihomoNodesPanel from '@/components/SystemMihomoNodesPanel.vue'
import StorageMigrationPanel from '@/components/StorageMigrationPanel.vue'
import PhotoViewer from '@/components/PhotoViewer.vue'
import CaptionPromptTest from '@/components/CaptionPromptTest.vue'
import { hideImages } from '@/composables/imageVisibility'
import type { Photo } from '@/types'

const settingStore = useSettingStore()
const message = ElMessage

async function confirmAction(content: string, title = '确认操作') {
  try {
    await ElMessageBox.confirm(content, title, { type: 'warning', confirmButtonText: '确定', cancelButtonText: '取消' })
    return true
  } catch { return false }
}

// ===== Settings menu structure =====
const navItems = [
  { key: 'profile', label: '个人设置', icon: '👤' },
  { key: 'display', label: '显示设置', icon: '🖼️' },
  { key: 'general', label: '主题风格', icon: '🎨' },
  { key: 'favicon', label: '网站图标', icon: '🌐' },
  { key: 'users', label: '用户管理', icon: '👥' },
  { key: 'folders', label: '扫描文件夹', icon: '📁' },
  { key: 'models', label: '模型管理', icon: '🤖' },
  { key: 'ai-index', label: 'AI 索引', icon: '✨' },
  { key: 'proxy', label: '系统代理配置', icon: '🔗' },
  { key: 'crawler-display', label: '爬虫图片显示', icon: '🖼️' },
  { key: 'crawler', label: '爬虫设置', icon: '🕸️' },
  { key: 'tags', label: '标签管理', icon: '🏷️' },
  { key: 'photos', label: '照片与视频', icon: '🖼️' },
  { key: 'timeline', label: '时间线设置', icon: '📅' },
  { key: 'tasks', label: '任务与日志', icon: '📋' },
  { key: 'storage', label: '存储管理', icon: '💾' },
  { key: 'system', label: '系统信息', icon: 'ℹ️' },
]

const sessionUser = (() => {
  try { return JSON.parse(sessionStorage.getItem('user') || 'null') as User | null }
  catch { return null }
})()
const isCurrentUserAdmin = sessionUser?.role === 'ADMIN'

const navGroups = computed(() => [
  { label: '个人', keys: ['profile'] },
  { label: '外观与偏好', keys: isCurrentUserAdmin ? ['display', 'general', 'favicon', 'crawler-display'] : ['display', 'general', 'crawler-display'] },
  { label: '媒体库', keys: ['folders', 'tags', 'photos', 'timeline'] },
  { label: '智能服务', keys: isCurrentUserAdmin ? ['models', 'ai-index', 'crawler', 'tasks'] : ['models', 'ai-index', 'tasks'] },
  { label: '管理', keys: isCurrentUserAdmin ? ['users', 'proxy', 'storage'] : ['storage'] },
  { label: '系统', keys: ['system'] },
].map(group => ({
  label: group.label,
  items: group.keys.map(key => navItems.find(item => item.key === key)!),
})))

const activeSection = ref('profile')
const pageVisible = ref(!document.hidden)
const taskListVisible = computed(() => pageVisible.value && activeSection.value === 'tasks')
const indexingPanelVisible = computed(() => pageVisible.value && activeSection.value === 'ai-index')

function updatePageVisibility() {
  pageVisible.value = !document.hidden
}

onMounted(() => document.addEventListener('visibilitychange', updatePageVisibility))
onUnmounted(() => document.removeEventListener('visibilitychange', updatePageVisibility))

// ===== General Settings =====
const namingRule = ref('original')
const faceThreshold = ref(50)
const searchThreshold = ref(80)
const defaultDetailedPrompt = '用中文详细描述这张照片。先交代场景和主要人物，再描述清楚可见的衣着款式、颜色、配饰，以及各人物的姿势、身体朝向、手部动作和与周围物体的关系。只写图中可见内容，省略模糊或被遮挡的细节，不推测身份、族裔或意图。没有人物时，描述主要物体、布局及可见细节。直接输出描述正文。'
const detailedPrompt = ref(defaultDetailedPrompt)
const communityPrompt = ref(defaultDetailedPrompt)
const gemmaPrompt = ref(defaultDetailedPrompt)
const savingDetailedPrompt = ref(false)
const promptTestVisible = ref(false)
type DetailedModel = 'qwen_caption' | 'qwen_abliterated' | 'gemma_caption'
type TestableCaptionModel = DetailedModel | 'blip' | 'blip_base' | 'ocr' | 'yolo' | 'insightface' | 'clip' | 'clip_large'
const promptTestModel = ref<TestableCaptionModel>('qwen_caption')
const blipTestPrompt = ref('')
const blipBaseTestPrompt = ref('')
const testPromptValue = computed(() => ({
  qwen_caption: detailedPrompt.value, qwen_abliterated: communityPrompt.value,
  gemma_caption: gemmaPrompt.value, blip: blipTestPrompt.value, blip_base: blipBaseTestPrompt.value,
  ocr: '', yolo: '', insightface: '', clip: '', clip_large: '',
}[promptTestModel.value]))

function openPromptTest(model: TestableCaptionModel) {
  promptTestModel.value = model
  promptTestVisible.value = true
}

async function selectTestPrompt(model: TestableCaptionModel, prompt: string) {
  const key = { qwen_caption: 'ai_detailed_caption_prompt', qwen_abliterated: 'ai_qwen_abliterated_prompt', gemma_caption: 'ai_gemma_caption_prompt', blip: 'ai_blip_test_prompt', blip_base: 'ai_blip_base_test_prompt', ocr: '', yolo: '', insightface: '', clip: '', clip_large: '' }[model]
  if (!key) return
  try {
    await settingStore.updateSettings({ [key]: prompt })
    if (model === 'qwen_caption') detailedPrompt.value = prompt
    else if (model === 'qwen_abliterated') communityPrompt.value = prompt
    else if (model === 'gemma_caption') gemmaPrompt.value = prompt
    else if (model === 'blip') blipTestPrompt.value = prompt
    else blipBaseTestPrompt.value = prompt
    message.success('已保存所选指令')
  } catch { message.error('保存指令失败，请重试') }
}

onMounted(async () => {
  await loadIndexStageSettings()
  namingRule.value = settingStore.getSetting('photo_naming_rule', 'original')
  faceThreshold.value = Number(settingStore.getSetting('ai_face_cluster_threshold', '50'))
  searchThreshold.value = Number(settingStore.getSetting('ai_search_similarity_threshold', '25'))
  detailedPrompt.value = settingStore.getSetting('ai_detailed_caption_prompt', '') || defaultDetailedPrompt
  communityPrompt.value = settingStore.getSetting('ai_qwen_abliterated_prompt', '') || defaultDetailedPrompt
  gemmaPrompt.value = settingStore.getSetting('ai_gemma_caption_prompt', '') || defaultDetailedPrompt
  blipTestPrompt.value = settingStore.getSetting('ai_blip_test_prompt', '')
  blipBaseTestPrompt.value = settingStore.getSetting('ai_blip_base_test_prompt', '')

  // Load users, tags, folders
  await Promise.all([
    ...(isCurrentUserAdmin ? [loadUsers()] : []),
    loadTags(),
    loadFolders(),
    loadModels(),
    loadStorageInfo(),
    loadSystemInfo(),
  ])
})

const namingOptions = [
  { value: 'original', label: '保留原名', example: 'IMG_20240101.jpg' },
  { value: 'date_original', label: '日期 + 原名', example: '2024-01-01_IMG_20240101.jpg' },
  { value: 'date_time', label: '日期时间', example: '20240101_123456.jpg' },
  { value: 'uuid', label: 'UUID', example: 'a1b2c3d4.jpg' },
  { value: 'timestamp', label: '时间戳', example: '1704067200000.jpg' },
]

// ===== User Management =====
const users = ref<User[]>([])
const showUserDialog = ref(false)
const newUser = ref({ username: '', password: '', role: 'USER', nickname: '' })
const enabledUserCount = computed(() => users.value.filter(user => user.enabled).length)

function userInitial(user: User) {
  return (user.nickname || user.username || '?').trim().slice(0, 1).toUpperCase()
}

async function loadUsers() {
  try {
    const { data } = await userApi.list()
    users.value = data
  } catch (e: any) {
    message.error(e.response?.data?.message || '加载用户列表失败')
  }
}

async function createUser() {
  try {
    await userApi.create(newUser.value)
    message.success('用户创建成功')
    showUserDialog.value = false
    newUser.value = { username: '', password: '', role: 'USER', nickname: '' }
    await loadUsers()
  } catch (e: any) {
    message.error(e.response?.data?.message || '创建失败')
  }
}

async function deleteUser(id: number, username: string) {
  if (!await confirmAction(`确定要删除用户“${username}”吗？此操作不可恢复。`, '删除用户')) return
  try {
    await userApi.delete(id)
    message.success('用户已删除')
    await loadUsers()
  } catch (e: any) {
    message.error(e.response?.data?.message || '删除失败')
  }
}

async function resetPassword(id: number) {
  let password = ''
  try {
    const result = await ElMessageBox.prompt('请输入新密码', '重置密码', { inputType: 'password', inputPattern: /.+/, inputErrorMessage: '密码不能为空', confirmButtonText: '重置', cancelButtonText: '取消' })
    password = result.value
  } catch { return }
  try {
    await userApi.resetPassword(id, password)
    message.success('密码已重置')
  } catch (e: any) {
    message.error(e.response?.data?.message || '重置失败')
  }
}

async function toggleEnabled(id: number) {
  try {
    await userApi.toggleEnabled(id)
    await loadUsers()
  } catch (e: any) {
    message.error(e.response?.data?.message || '操作失败')
  }
}

// ===== Tag Management =====
const tags = ref<Tag[]>([])
const showTagDialog = ref(false)
const newTag = ref({ name: '', color: '#0a84ff', description: '' })
const editingTag = ref<Tag | null>(null)
const showEditTagDialog = ref(false)
const editTagData = ref({ name: '', color: '#0a84ff', description: '' })
const tagSearchQuery = ref('')

const presetColors = ['#ff3b30', '#ff9500', '#ffcc00', '#34c759', '#00d4ff', '#007aff', '#af52de', '#ff2d55', '#8e8e93']

async function loadTags() {
  try {
    const { data } = await tagApi.list()
    tags.value = data
  } catch { /* ignore */ }
}

async function createTag() {
  try {
    await tagApi.create(newTag.value)
    message.success('标签创建成功')
    showTagDialog.value = false
    newTag.value = { name: '', color: '#0a84ff', description: '' }
    await loadTags()
  } catch (e: any) {
    message.error(e.response?.data?.message || '创建失败')
  }
}

async function deleteTag(id: number, name: string, count: number) {
  if (!await confirmAction(`确定要删除标签“${name}”吗？关联照片数：${count}。删除后仅解除关联，不删除照片。`, '删除标签')) return
  try {
    await tagApi.delete(id)
    message.success('标签已删除')
    await loadTags()
  } catch (e: any) {
    message.error(e.response?.data?.message || '删除失败')
  }
}

async function updateTagColor(tag: Tag, color: string) {
  try {
    await tagApi.update(tag.id, { color })
    tag.color = color
    message.success('颜色已更新')
  } catch (e: any) {
    message.error(e.response?.data?.message || '更新失败')
  }
}

function openEditTagDialog(tag: Tag) {
  editingTag.value = tag
  editTagData.value = { name: tag.name, color: tag.color || '#0a84ff', description: tag.description || '' }
  showEditTagDialog.value = true
}

async function saveEditedTag() {
  if (!editingTag.value) return
  if (!editTagData.value.name.trim()) {
    message.warning('标签名称不能为空')
    return
  }
  try {
    await tagApi.update(editingTag.value.id, {
      name: editTagData.value.name,
      color: editTagData.value.color,
      description: editTagData.value.description,
    })
    message.success('标签已更新')
    showEditTagDialog.value = false
    await loadTags()
  } catch (e: any) {
    message.error(e.response?.data?.message || '更新失败')
  }
}

// ===== Folder Management =====
const folders = ref<ScanFolder[]>([])
const showFolderDialog = ref(false)
const newFolder = ref({ name: '', path: '', description: '', storageMode: 'COPY' })
const selectedBrowsePath = ref('')

function openFolderDialog() {
  newFolder.value = { name: '', path: '', description: '', storageMode: 'COPY' }
  selectedBrowsePath.value = ''
  showFolderDialog.value = true
}

async function loadFolderTreeNode(node: any, resolve: (items: BrowseItem[]) => void) {
  try {
    const path = node.level === 0 ? '' : node.data.path
    const { data } = await folderApi.browse(path)
    resolve(data.filter(item => item.isDirectory && item.readable))
  } catch (e: any) {
    resolve([])
    message.error(e.response?.data?.message || '无法读取该目录')
  }
}

function selectBrowseFolder(item: BrowseItem) {
  selectedBrowsePath.value = item.path
  newFolder.value.path = item.path
  newFolder.value.name = item.path
}

async function loadFolders() {
  try {
    const { data } = await folderApi.list()
    folders.value = data
  } catch { /* ignore */ }
}

async function createFolder() {
  if (!newFolder.value.path) {
    message.warning('请从目录树中选择文件夹')
    return
  }
  if (!newFolder.value.name.trim()) newFolder.value.name = newFolder.value.path
  try {
    await folderApi.create(newFolder.value)
    message.success('文件夹已添加')
    showFolderDialog.value = false
    newFolder.value = { name: '', path: '', description: '', storageMode: 'COPY' }
    await loadFolders()
  } catch (e: any) {
    message.error(e.response?.data?.message || '添加失败')
  }
}

async function toggleFolderEnabled(id: number) {
  try {
    await folderApi.toggleEnabled(id)
    await loadFolders()
  } catch (e: any) {
    message.error(e.response?.data?.message || '操作失败')
  }
}

async function toggleFolderHidden(id: number) {
  try {
    await folderApi.toggleHidden(id)
    await loadFolders()
  } catch (e: any) {
    message.error(e.response?.data?.message || '操作失败')
  }
}

async function scanFolder(id: number) {
  try {
    await folderApi.scan(id)
    message.success('扫描已开始')
    await loadFolders()
  } catch (e: any) {
    message.error(e.response?.data?.message || '扫描失败')
  }
}

async function scanAll() {
  try {
    await folderApi.scanAll()
    message.success('全部扫描已开始')
  } catch (e: any) {
    message.error(e.response?.data?.message || '操作失败')
  }
}

async function deleteFolder(id: number, name: string) {
  if (!await confirmAction(`确定要删除扫描文件夹“${name}”吗？`, '删除扫描文件夹')) return
  try {
    await folderApi.delete(id)
    message.success('文件夹已删除')
    await loadFolders()
  } catch (e: any) {
    message.error(e.response?.data?.message || '删除失败')
  }
}

// ===== Model Management =====
const modelRoot = ref('/models')
const models = ref<ModelStatus[]>([])
const modelLoading = ref(false)
const modelViewMode = ref<'local' | 'online' | 'downloads'>('local')
const modelDownloadProxyId = ref(0)
const modelDownloadProxyOptions = ref<Awaited<ReturnType<typeof settingApi.getModelDownloadProxy>>['data']['options']>([])
const modelNodeGroups = ref<Awaited<ReturnType<typeof settingApi.getMihomoGroups>>['data']>([])
const modelNodeGroupId = ref(0)
const modelDownloadNode = ref('')
const modelMihomo = computed(() => modelDownloadProxyOptions.value.find(option => option.id === modelDownloadProxyId.value && option.type === 'MIHOMO'))
const modelNodeManagerOpen = ref(false)
const modelNodeGroupsError = ref(false)
const modelNodeGroup = computed(() => modelNodeGroups.value.find(group => group.id === modelNodeGroupId.value))
const modelDownloadProxyLoading = ref(false)
const modelDownloadProxyReady = ref(false)
const modelDownloadProxySaving = ref(false)

async function loadModelDownloadProxy() {
  modelDownloadProxyLoading.value = true
  modelDownloadProxyReady.value = false
  try {
    const { data } = await settingApi.getModelDownloadProxy()
    modelDownloadProxyId.value = data.proxyId ?? 0
    modelDownloadProxyOptions.value = data.options
    modelNodeGroupId.value = data.nodeGroupId ?? 0
    modelDownloadNode.value = data.node ?? ''
    modelDownloadProxyReady.value = true
    modelNodeGroups.value = []
    modelNodeGroupsError.value = false
    if (modelMihomo.value) {
      try {
        modelNodeGroups.value = (await settingApi.getMihomoGroups(modelMihomo.value.id)).data
      } catch {
        modelNodeGroupsError.value = true
      }
    }
  } catch {
    message.error('加载模型下载代理配置失败')
  } finally {
    modelDownloadProxyLoading.value = false
  }
}

watch([activeSection, modelViewMode], ([section, mode]) => {
  if (isCurrentUserAdmin && section === 'models' && mode === 'online') void loadModelDownloadProxy()
})

async function saveModelDownloadProxy(proxyId: number, groupId = 0, node = '') {
  modelDownloadProxySaving.value = true
  try {
    await settingApi.setModelDownloadProxy(proxyId || null, groupId || null, node || null)
    await loadModelDownloadProxy()
    message.success('模型下载代理已保存')
  } catch (error: any) {
    message.error(error.response?.data?.message || '保存模型下载代理失败')
    await loadModelDownloadProxy()
  } finally {
    modelDownloadProxySaving.value = false
  }
}

const modelCatalog = ref<ModelCatalogItem[]>([])
const configuredModels = ref<ModelStatus[]>([])
const onlineCapability = ref<ModelCatalogItem | null>(null)
const onlineModels = ref<OnlineModel[]>([])
const downloadTasks = ref<DownloadTask[]>([])
const downloadPollTimer = ref<number | null>(null)
const submittingActivation = ref<string | null>(null)
const modelActivationBusy = computed(() => submittingActivation.value !== null
  || downloadTasks.value.some(task => task.status === 'INSTALLING'))
let pollingDownloads = false
let downloadRevision = 0

const modelLabels: Record<ModelName, string> = {
  clip: 'Chinese-CLIP 语义模型',
  clip_large: 'Chinese-CLIP ViT-L/14',
  insightface: 'InsightFace 人脸模型',
  yolo: 'YOLO 目标检测模型',
  blip: 'BLIP-2 高级图片描述',
  blip_base: 'BLIP Base 基础图片描述',
  ocr: 'Tesseract 文字识别模型',
  translation: 'OPUS-MT 图片描述翻译',
  qwen_caption: 'Qwen2.5-VL 详细描述',
  qwen_abliterated: 'Qwen2.5-VL 社区版详细描述',
  gemma_caption: 'Gemma 3 4B 社区版详细描述',
}

const typeToAiName = computed(() => Object.fromEntries(modelCatalog.value.map(item => [item.key, item.modelName])))
const visibleOnlineModels = computed(() => onlineCapability.value
  ? onlineModels.value.filter(model => model.modelName === onlineCapability.value?.modelName)
  : onlineModels.value)

function supportedTypes(modelName: ModelName) {
  return modelCatalog.value.filter(item => item.modelName === modelName)
}

function findOnlineModels(item: ModelCatalogItem) {
  onlineCapability.value = item
  modelViewMode.value = 'online'
}

async function viewLocalModel(model: OnlineModel) {
  modelViewMode.value = 'local'
  await nextTick()
  document.getElementById('local-model-' + model.typeKey)?.scrollIntoView({ block: 'nearest' })
}

function getConfiguredModel(modelName: ModelName) {
  return configuredModels.value.find(model => model.name === modelName)
}

function isConfiguredOnlineModel(model: OnlineModel) {
  const path = getConfiguredModel(model.modelName)?.path ?? ''
  const installed = path.replace(/\\/g, '/').match(/(?:^|\/)installed\/dl-[0-9a-f-]+\/(.+)$/i)
  return !!installed && installed[1] === model.installedArtifact
}

function canActivateOnlineModel(model: OnlineModel) {
  const current = getConfiguredModel(model.modelName)
  return !!getReadyDownload(model.id) &&
    (!isConfiguredOnlineModel(model) || !current?.enabled || !current.exists || !!current.error)
}

function getOnlineModelState(model: OnlineModel) {
  if (isActivatingModel(model.id)) return '正在启用'
  if (isConfiguredOnlineModel(model)) {
    const status = getConfiguredModel(model.modelName)!
    if (!status.enabled) return '当前配置 · 未启用'
    if (status.error || !status.exists) return '当前配置 · 不可用'
    return status.loaded ? '当前使用' : '当前配置 · 按需加载'
  }
  const downloaded = getReadyDownload(model.id)
  return downloaded?.status === 'INSTALLED' ? '已安装 · 未设为当前' : downloaded ? '已下载 · 待启用' : ''
}

function getReadyDownload(modelId: string) {
  return downloadTasks.value.find(task => task.modelId === modelId &&
    (task.status === 'COMPLETED' || task.status === 'INSTALLED'))
}

function isActivatingModel(modelId: string) {
  return downloadTasks.value.some(task => task.modelId === modelId &&
    (task.status === 'INSTALLING' || submittingActivation.value === task.taskId))
}

function getOnlineModelSize(model: OnlineModel) {
  const task = downloadTasks.value.find(item => item.modelId === model.id &&
    ['COMPLETED', 'INSTALLING', 'INSTALLED'].includes(item.status))
  const bytes = task?.totalSize || task?.downloadedSize || model.size
  return bytes > 0 ? formatSize(bytes) : '下载时获取'
}

function recordConfiguredModel(model: ModelStatus) {
  configuredModels.value = configuredModels.value.map(current => current.name === model.name ? { ...model } : current)
}


const modelLoadErrors = ref<string[]>([])
let modelLoadSequence = 0

async function loadModels() {
  const sequence = ++modelLoadSequence
  modelLoading.value = true
  modelLoadErrors.value = []
  try {
    await Promise.allSettled([
      settingApi.getModels().then(({ data }) => {
        if (sequence !== modelLoadSequence) return
        modelRoot.value = data.root
        models.value = data.models
        configuredModels.value = models.value.map(model => ({ ...model }))
      }).catch(() => {
        if (sequence === modelLoadSequence) modelLoadErrors.value.push('无法读取 AI 服务的本地模型状态，请检查 AI 服务是否正常运行。')
      }),
      settingApi.getModelCatalog().then(({ data }) => {
        if (sequence === modelLoadSequence) modelCatalog.value = data
      }).catch(() => {
        if (sequence === modelLoadSequence) modelLoadErrors.value.push('无法读取模型类型目录。')
      }),
      settingApi.getOnlineModels().then(({ data }) => {
        if (sequence === modelLoadSequence) onlineModels.value = data
      }).catch(() => {
        if (sequence === modelLoadSequence) modelLoadErrors.value.push('无法读取在线模型目录。')
      }),
      settingApi.getAllDownloads().then(({ data }) => {
        if (sequence !== modelLoadSequence) return
        downloadTasks.value = Object.values(data)
        if (downloadTasks.value.some(task => ['DOWNLOADING', 'PENDING', 'INSTALLING'].includes(task.status))) {
          startDownloadPolling()
        }
      }).catch(() => {
        if (sequence === modelLoadSequence) modelLoadErrors.value.push('无法读取模型下载任务。')
      }),
    ])
  } finally {
    if (sequence === modelLoadSequence) modelLoading.value = false
  }
}

function startDownloadPolling() {
  if (downloadPollTimer.value) return
  downloadPollTimer.value = window.setInterval(async () => {
    if (pollingDownloads) return
    pollingDownloads = true
    const revision = downloadRevision
    try {
      const { data } = await settingApi.getAllDownloads()
      if (revision !== downloadRevision) return
      downloadTasks.value = Object.values(data)
      // Stop polling if no active downloads
      if (!downloadTasks.value.some(t => t.status === 'DOWNLOADING' || t.status === 'PENDING' || t.status === 'INSTALLING')) {
        stopDownloadPolling()
      }
    } catch { /* Retry on the next poll. */ }
    finally { pollingDownloads = false }
  }, 2000)
}

function stopDownloadPolling() {
  if (downloadPollTimer.value) {
    clearInterval(downloadPollTimer.value)
    downloadPollTimer.value = null
  }
}

async function saveModel(model: ModelStatus) {
  modelLoading.value = true
  try {
    const { data } = await settingApi.configureModel(model.name, model.path, model.enabled, model.device ?? 'auto')
    Object.assign(model, data)
    if (!data.error) recordConfiguredModel(data)
    data.loaded ? message.success(`${modelLabels[model.name]} 已加载`) : message.warning(data.error || '配置已保存')
  } catch (e: any) {
    message.error(e.response?.data?.message || '保存失败')
  } finally { modelLoading.value = false }
}

async function reloadModel(model: ModelStatus) {
  modelLoading.value = true
  try {
    const { data } = await settingApi.reloadModel(model.name)
    Object.assign(model, data)
    recordConfiguredModel(data)
    data.loaded ? message.success('模型重新加载成功') : message.error(data.error || '加载失败')
  } finally { modelLoading.value = false }
}

// Online model download
async function startDownload(model: OnlineModel) {
  try {
    await settingApi.startDownload(model.id)
    message.success(`开始下载: ${model.name}`)
    await refreshDownloads()
    startDownloadPolling()
  } catch (e: any) {
    message.error(e.response?.data?.message || '下载失败')
  }
}

async function pauseDownload(taskId: string) {
  try { await settingApi.pauseDownload(taskId); await refreshDownloads() }
  catch { message.error('操作失败') }
}

async function resumeDownload(taskId: string) {
  try { await settingApi.resumeDownload(taskId); await refreshDownloads(); startDownloadPolling() }
  catch { message.error('操作失败') }
}

async function cancelDownload(taskId: string) {
  if (!await confirmAction('确定要取消此下载吗？', '取消下载')) return
  try { await settingApi.cancelDownload(taskId); await refreshDownloads() }
  catch { message.error('操作失败') }
}

async function retryDownload(taskId: string) {
  try { await settingApi.retryDownload(taskId); await refreshDownloads(); startDownloadPolling() }
  catch { message.error('操作失败') }
}

async function setCurrentModel(taskId: string) {
  if (modelActivationBusy.value) return
  submittingActivation.value = taskId
  downloadRevision++
  try {
    const { data } = await settingApi.setCurrentModel(taskId)
    downloadRevision++
    const wasInstalling = downloadTasks.value.some(task => task.taskId === taskId && task.status === 'INSTALLING')
    downloadTasks.value = downloadTasks.value.map(task => task.taskId === taskId ? data : task)
    if (data.status === 'INSTALLING') startDownloadPolling()
    else if (!wasInstalling) void showActivationResult(data)
  } catch (error: any) {
    message.error(error.response?.data?.message || error.message || '模型激活失败')
    await refreshDownloads()
    if (downloadTasks.value.some(task => task.status === 'INSTALLING')) startDownloadPolling()
  } finally { submittingActivation.value = null }
}

async function showActivationResult(task: DownloadTask) {
  if (task.status !== 'INSTALLED') {
    message.error(task.errorMessage || '模型未成功加载')
    return
  }
  message.success('已设为当前模型')
  const name = typeToAiName.value[task.typeKey]
  if (name && task.installedPath) {
    const active: ModelStatus = { name, path: task.installedPath, enabled: true, exists: true, loaded: true, error: null }
    recordConfiguredModel(active)
    models.value = models.value.map(model => model.name === name ? active : model)
  }
  try {
    const { data } = await settingApi.getModels()
    configuredModels.value = data.models.map(model => ({ ...model }))
    const active = data.models.find(model => model.name === name)
    if (active) models.value = models.value.map(model => model.name === name ? active : model)
  } catch { message.warning('模型已启用，暂时无法刷新本地配置') }
}

watch(downloadTasks, (current, previous) => {
  for (const task of current) {
    if (task.status !== 'INSTALLED' && !(task.status === 'COMPLETED' && task.errorMessage)) continue
    if (previous.some(item => item.taskId === task.taskId && item.status === 'INSTALLING')) {
      void showActivationResult(task)
    }
  }
})

async function refreshDownloads() {
  try {
    const { data } = await settingApi.getAllDownloads()
    downloadTasks.value = Object.values(data)
  } catch { /* ignore */ }
}

function formatSize(size: number | null): string {
  if (size == null) return '-'
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
  if (size < 1024 * 1024 * 1024) return `${(size / 1024 / 1024).toFixed(1)} MB`
  return `${(size / 1024 / 1024 / 1024).toFixed(2)} GB`
}

function formatFolderSize(size: unknown): string {
  const bytes = Number(size) || 0
  if (bytes >= 1024 ** 3) return `${(bytes / 1024 ** 3).toFixed(2)} GB`
  return `${(bytes / 1024 ** 2).toFixed(1)} MB`
}

function formatDownloadSpeed(task: DownloadTask): string {
  if (task.status !== 'DOWNLOADING') return ''
  // This is a rough estimate based on progress
  const elapsed = task.startTime ? (Date.now() - new Date(task.startTime).getTime()) / 1000 : 0
  if (elapsed <= 0 || task.downloadedSize <= 0) return '-'
  const speed = task.downloadedSize / elapsed
  if (speed < 1024 * 1024) return `${(speed / 1024).toFixed(1)} KB/s`
  return `${(speed / 1024 / 1024).toFixed(1)} MB/s`
}

function formatEta(task: DownloadTask): string {
  if (task.status !== 'DOWNLOADING' || task.totalSize <= 0 || task.downloadedSize <= 0) return ''
  const elapsed = task.startTime ? (Date.now() - new Date(task.startTime).getTime()) / 1000 : 0
  if (elapsed <= 0) return '-'
  const speed = task.downloadedSize / elapsed
  if (speed <= 0) return '-'
  const remaining = (task.totalSize - task.downloadedSize) / speed
  if (remaining < 60) return `${Math.ceil(remaining)}s`
  if (remaining < 3600) return `${Math.ceil(remaining / 60)}m`
  return `${Math.ceil(remaining / 3600)}h`
}

function getDownloadStatusText(status: DownloadStatus): string {
  const map: Record<string, string> = {
    PENDING: '等待中',
    DOWNLOADING: '下载中',
    PAUSED: '已暂停',
    COMPLETED: '已完成',
    FAILED: '下载失败',
    CANCELLED: '已取消',
    INSTALLING: '安装中',
    INSTALLED: '已安装',
  }
  return map[status] || status
}

function getDownloadStatusClass(status: DownloadStatus): string {
  return status.toLowerCase()
}

// Check if online model is already downloaded
function getActiveDownloadForModel(modelId: string): DownloadTask | null {
  return downloadTasks.value.find(t => t.modelId === modelId && (t.status === 'DOWNLOADING' || t.status === 'PENDING' || t.status === 'PAUSED')) || null
}

function getModelStatusText(typeKey: string): string {
  if (typeKey === 'duplicate_detection') return '内置功能'
  const name = typeToAiName.value[typeKey]
  if (!name) return '暂未支持'
  const status = getConfiguredModel(name)
  if (!status?.enabled) return '未启用'
  if (status.loaded) return '使用中'
  if (status.error) return '加载失败'
  return status.exists ? '已安装' : '未配置'
}

function getModelStatusClass(typeKey: string): string {
  const text = getModelStatusText(typeKey)
  if (text === '使用中') return 'in-use'
  if (text === '已安装') return 'installed'
  if (text === '加载失败') return 'failed'
  if (text === '未配置') return 'not-configured'
  return 'not-downloaded'
}

// ===== Settings save =====
async function saveDetailedPrompt(reset = false) {
  const prompt = reset ? defaultDetailedPrompt : detailedPrompt.value.trim()
  if (!prompt) {
    message.warning('请输入详细描述指令')
    return
  }
  savingDetailedPrompt.value = true
  try {
    await settingStore.updateSettings({ ai_detailed_caption_prompt: reset ? '' : prompt })
    detailedPrompt.value = prompt
    message.success(reset ? '已恢复默认指令' : '详细描述指令已保存')
  } catch {
    message.error('保存详细描述指令失败')
  } finally {
    savingDetailedPrompt.value = false
  }
}
async function saveCommunityPrompt(reset = false) {
  const prompt = reset ? defaultDetailedPrompt : communityPrompt.value.trim()
  if (!prompt) { message.warning('请输入详细描述指令'); return }
  savingDetailedPrompt.value = true
  try {
    await settingStore.updateSettings({ ai_qwen_abliterated_prompt: reset ? '' : prompt })
    communityPrompt.value = prompt
    message.success(reset ? '已恢复默认指令' : '社区版指令已保存')
  } catch { message.error('保存详细描述指令失败') }
  finally { savingDetailedPrompt.value = false }
}
async function saveGemmaPrompt(reset = false) {
  const prompt = reset ? defaultDetailedPrompt : gemmaPrompt.value.trim()
  if (!prompt) { message.warning('请输入详细描述指令'); return }
  savingDetailedPrompt.value = true
  try {
    await settingStore.updateSettings({ ai_gemma_caption_prompt: reset ? '' : prompt })
    gemmaPrompt.value = prompt
    message.success(reset ? '已恢复默认指令' : 'Gemma 指令已保存')
  } catch { message.error('保存详细描述指令失败') }
  finally { savingDetailedPrompt.value = false }
}
async function handleNamingRuleChange() {
  await settingStore.updateSettings({ photo_naming_rule: namingRule.value })
}

async function handleThresholdChange() {
  await settingStore.updateSettings({ ai_face_cluster_threshold: String(faceThreshold.value) })
}

async function handleSearchThresholdChange() {
  await settingStore.updateSettings({ ai_search_similarity_threshold: String(searchThreshold.value) })
}

function formatSizeLocal(size: number | null) {
  if (size == null) return '-'
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
  return `${(size / 1024 / 1024).toFixed(1)} MB`
}

function formatDate(dateStr: string | null): string {
  if (!dateStr) return '-'
  return new Date(dateStr).toLocaleString('zh-CN')
}

// Cleanup download polling on unmount
import { onUnmounted } from 'vue'
onUnmounted(() => stopDownloadPolling())

// ===== Tasks & Logs =====
const tasks = ref<AiTask[]>([])
const taskFilter = ref<'all' | 'running' | 'completed' | 'failed'>('all')
const taskPage = ref(1)
const taskPageSize = ref(20)
const taskTotal = ref(0)
const taskPageCount = computed(() => Math.max(1, Math.ceil(taskTotal.value / taskPageSize.value)))
const taskLoading = ref(false)
let taskRequest = 0
const taskResult = ref<AiTask | null>(null)
const taskResultVisible = ref(false)
let taskListTimer: ReturnType<typeof setTimeout> | undefined
let taskListGeneration = 0
const taskDetailRefresh = ref(0)
const taskDetails = computed(() => {
  try { return JSON.parse(taskResult.value?.resultJson || '{}') }
  catch { return {} }
})
const stageLabels: Record<string, string> = {
  storage: '读取照片', clip: '语义向量', clip_large: '增强语义向量', insightface: '人脸与人物',
  yolo: '物体与分类', ocr: 'OCR 文字', blip_base: '基础描述', blip: '高级描述', qwen_caption: 'Qwen 原版详细描述', qwen_abliterated: 'Qwen 社区版详细描述', gemma_caption: 'Gemma 详细描述',
  translation_base: '基础描述翻译', translation: '高级描述翻译',
}
const stageStatusLabels: Record<string, string> = {
  pending: '等待处理', running: '处理中', completed: '本次完成',
  failed: '失败', existing: '已有索引', disabled: '模型未启用', skipped: '无需处理',
}
const taskPhoto = ref<Awaited<ReturnType<typeof photoApi.getDetail>>['data'] | null>(null)
const taskPhotoError = ref(false)
const taskPhotos = ref<Photo[]>([])
const taskPhotosPage = ref(1)
const taskPhotosLoading = ref(false)
const taskPhotoViewer = ref(false)
const taskPhotoViewerIndex = ref(0)
const selectedTaskPhotoIds = computed<number[]>(() => {
  try {
    const ids = JSON.parse(taskResult.value?.photoIdsJson || '[]')
    return Array.isArray(ids) ? ids.filter((id): id is number => Number.isSafeInteger(id) && id > 0) : []
  } catch { return [] }
})
const displayedTaskPhotoIds = computed(() => {
  if (selectedTaskPhotoIds.value.length) return selectedTaskPhotoIds.value
  return resultPhotoId.value ? [resultPhotoId.value] : []
})
const resultPhotoId = computed(() => {
  if (taskResult.value?.type !== 'INDEX') return null
  const currentId = taskDetails.value.photoId
  if (Number.isSafeInteger(currentId) && currentId > 0) return currentId as number
  try {
    const ids = JSON.parse(taskResult.value.photoIdsJson || '[]')
    return Array.isArray(ids) && ids.length === 1 && Number.isSafeInteger(ids[0]) ? ids[0] : null
  } catch { return null }
})
watch([resultPhotoId, taskResultVisible, taskDetailRefresh], async ([id, visible], _previous, onCleanup) => {
  let active = true
  onCleanup(() => { active = false })
  if (!visible || taskPhoto.value?.id !== id) taskPhoto.value = null
  taskPhotoError.value = false
  if (!id || !visible) return
  try {
    const { data } = await photoApi.getDetail(id)
    if (active) taskPhoto.value = data
  } catch {
    if (active) taskPhotoError.value = true
  }
})
watch([() => taskResult.value?.id, taskResultVisible], () => { taskPhotosPage.value = 1 })
watch([() => displayedTaskPhotoIds.value.join(','), taskPhotosPage, taskResultVisible], async ([idList, page, visible], _old, onCleanup) => {
  let active = true
  onCleanup(() => { active = false })
  const ids = idList ? idList.split(',').map(Number) : []
  taskPhotos.value = []
  if (!visible || !ids.length) { taskPhotosLoading.value = false; return }
  taskPhotosLoading.value = true
  const results = await Promise.allSettled(ids.slice((page - 1) * 12, page * 12).map(id => photoApi.get(id)))
  if (!active) return
  taskPhotos.value = results.flatMap(result => result.status === 'fulfilled' ? [result.value.data] : [])
  taskPhotosLoading.value = false
}, { immediate: true })

function openTaskPhoto(index: number) {
  taskPhotoViewerIndex.value = index
  taskPhotoViewer.value = true
}
const indexingSubmitting = ref(false)
const defaultIndexStages: ModelName[] = ['clip', 'clip_large', 'insightface', 'yolo', 'ocr', 'blip_base', 'translation']
const advancedIndexStages: ModelName[] = ['blip', 'qwen_caption', 'qwen_abliterated', 'gemma_caption']
const indexStageGroups = [
  { label: '常规索引', stages: defaultIndexStages },
  { label: '高级与详细描述', stages: advancedIndexStages },
]
const indexStagePreference = 'ai_missing_index_stages'
const indexStages = ref<ModelName[]>([])
const indexStagesReady = ref(false)
const indexStagesLoading = ref(false)
const indexStagesSaving = ref(false)
const enabledIndexStages = computed(() => new Set(models.value.filter(model => model.enabled).map(model => model.name)))
const runnableIndexStages = computed(() => indexStages.value.filter(stage => enabledIndexStages.value.has(stage)))

async function loadIndexStageSettings() {
  indexStagesLoading.value = true
  try {
    const settings = await settingStore.fetchSettings()
    if (settings) restoreIndexStages(settings)
  } finally { indexStagesLoading.value = false }
}

function restoreIndexStages(settings: Record<string, string>) {
  const saved = settings[indexStagePreference]
  const allowed = saved == null ? advancedIndexStages.filter(stage => stage !== 'blip')
    : [...defaultIndexStages, ...advancedIndexStages]
  let stored: ModelName[] = []
  try {
    const value: unknown = JSON.parse(saved ?? settings.ai_detailed_models ?? '[]')
    if (Array.isArray(value)) stored = allowed.filter(stage => value.includes(stage))
  } catch { /* Invalid stored selections are ignored. */ }
  indexStages.value = saved == null ? [...defaultIndexStages, ...stored] : stored
  indexStagesReady.value = true
}

async function saveIndexStages(showConfirmation = true) {
  indexStagesSaving.value = true
  try {
    await settingStore.updateSettings({ [indexStagePreference]: JSON.stringify(indexStages.value) })
    if (showConfirmation) message.success('补建索引配置已保存到当前账号')
    return true
  } catch {
    message.error('保存补建索引配置失败，请重试')
    return false
  } finally { indexStagesSaving.value = false }
}
const indexingJob = ref<{ taskId: number; count: number } | null>(null)
const indexingStatus = ref<AiTask | null>(null)
const indexingChecked = ref(false)
let indexingTimer: ReturnType<typeof setTimeout> | undefined
let indexingMounted = true
let indexingPolling = false
const indexingRunning = computed(() => !!indexingJob.value &&
  (!indexingStatus.value || ['PENDING', 'RUNNING', 'PAUSED'].includes(indexingStatus.value.status)))

async function pollIndexing() {
  const job = indexingJob.value
  if (!job || !indexingPanelVisible.value || !indexingRunning.value || indexingPolling) return
  indexingPolling = true
  try {
    const { data } = await taskApi.get(job.taskId)
    if (!indexingMounted || indexingJob.value?.taskId !== job.taskId) return
    indexingStatus.value = data
  } catch { /* Retry temporary errors while the task is running. */ }
  finally { indexingPolling = false }
  if (indexingMounted && indexingPanelVisible.value && indexingRunning.value) {
    indexingTimer = setTimeout(pollIndexing, 2000)
  }
}

async function indexMissingPhotos() {
  if (!indexStagesReady.value || indexStagesSaving.value || indexingSubmitting.value || indexingRunning.value
      || !runnableIndexStages.value.length) return
  const stages = runnableIndexStages.value
  indexingSubmitting.value = true
  try {
    if (!await saveIndexStages(false)) return
    const { data } = await photoApi.indexMissing(stages)
    if (!indexingMounted) return
    indexingChecked.value = true
    indexingStatus.value = null
    indexingJob.value = data.taskId ? data : null
    if (data.taskId) {
      message.success(`已提交补建任务，待处理 ${data.count} 张照片`)
    } else {
      message.info('没有需要补建索引的照片')
    }
  } catch (error: any) {
    message.error(error?.response?.data?.message || '提交补建索引失败')
  } finally { indexingSubmitting.value = false }
}

function openIndexingTasks() {
  taskFilter.value = 'all'
  taskPage.value = 1
  activeSection.value = 'tasks'
}

watch([indexingPanelVisible, indexingJob], () => {
  clearTimeout(indexingTimer)
  void pollIndexing()
})

onUnmounted(() => { indexingMounted = false; clearTimeout(indexingTimer) })

watch([taskListVisible, taskResultVisible, () => taskResult.value?.id], ([panelVisible, dialogVisible, taskId], _old, onCleanup) => {
  if (!panelVisible || !dialogVisible || taskId == null) return
  let active = true
  const id = taskId
  let taskDetailTimer: ReturnType<typeof setTimeout> | undefined
  onCleanup(() => {
    active = false
    clearTimeout(taskDetailTimer)
  })
  void refreshTaskResult()

  async function refreshTaskResult() {
    if (!active || !taskListVisible.value || !taskResultVisible.value) return
    try {
      const { data } = await taskApi.get(id)
      if (!active) return
      taskResult.value = data
      taskDetailRefresh.value++
    } catch { /* Retry on the next refresh. */ }
    if (active && taskListVisible.value && taskResultVisible.value && taskResult.value &&
        ['RUNNING', 'PENDING', 'PAUSED'].includes(taskResult.value.status)) {
      taskDetailTimer = setTimeout(refreshTaskResult, 2000)
    }
  }
})

function showTaskResult(task: AiTask) {
  taskResult.value = task
  taskResultVisible.value = true
}
function closeTaskResult() {
  taskResult.value = null
}
onUnmounted(() => {
  clearTimeout(taskListTimer)
  taskListGeneration++
})

async function loadTasks(silent = false) {
  if (!taskListVisible.value) return
  const request = ++taskRequest
  if (!silent) taskLoading.value = true
  try {
    const { data } = await taskApi.list(taskPage.value - 1, taskPageSize.value, taskFilter.value)
    if (request !== taskRequest) return
    const lastPage = Math.max(1, data.totalPages)
    taskTotal.value = data.totalElements
    if (taskPage.value > lastPage) {
      taskPage.value = lastPage
      if (data.totalElements > 0) {
        await loadTasks(silent)
        return
      }
    }
    tasks.value = data.content
  } catch {
    if (request === taskRequest && !silent) message.error('加载任务列表失败')
  } finally {
    if (request === taskRequest) taskLoading.value = false
  }
}

async function pollTaskList(generation: number) {
  if (!taskListVisible.value || generation !== taskListGeneration) return
  if (!taskLoading.value) await loadTasks(true)
  if (taskListVisible.value && generation === taskListGeneration) {
    taskListTimer = setTimeout(() => pollTaskList(generation), 3000)
  }
}

watch(taskListVisible, visible => {
  clearTimeout(taskListTimer)
  const generation = ++taskListGeneration
  if (visible) void pollTaskList(generation)
})

watch(taskFilter, () => {
  taskPage.value = 1
  void loadTasks()
})

function changeTaskPage(page: number) {
  if (page === taskPage.value) return
  taskPage.value = page
  void loadTasks()
}

function changeTaskPageSize(size: number) {
  taskPageSize.value = size
  taskPage.value = 1
  void loadTasks()
}

const controllingTask = ref<number | null>(null)
function canControlTask(task: AiTask) {
  return task.type === 'INDEX' && ['PENDING', 'RUNNING', 'PAUSED'].includes(task.status)
}
async function controlTask(task: AiTask, action: 'pause' | 'resume' | 'stop') {
  if (controllingTask.value !== null) return
  controllingTask.value = task.id
  try {
    const { data } = await taskApi.control(task.id, action)
    tasks.value = tasks.value.map(row => row.id === data.id ? data : row)
    void loadTasks()
    if (taskResult.value?.id === data.id) taskResult.value = data
    if (indexingJob.value?.taskId === data.id) indexingStatus.value = data
  } catch (error: any) {
    message.error(error?.response?.data?.message || '任务操作失败，请刷新后重试')
    void loadTasks()
  } finally {
    controllingTask.value = null
  }
}

async function retryTask(task: AiTask) {
  if (controllingTask.value !== null) return
  controllingTask.value = task.id
  try {
    const { data } = await taskApi.retry(task.id)
    if (!data.taskId) message.info(data.message || '没有需要处理的照片')
    else {
      message.success(`已创建任务 #${data.taskId}`)
      if (data.legacy) message.warning('历史任务未保存完整参数，已根据现有记录恢复可识别的项目')
      taskFilter.value = 'all'
      taskPage.value = 1
      void loadTasks()
    }
  } catch (error: any) {
    message.error(error.response?.data?.message || '重新执行失败')
  } finally { controllingTask.value = null }
}

function getTaskTypeText(type: string): string {
  const map: Record<string, string> = {
    INDEX: '照片索引',
    TRAIN: 'AI 训练',
    DEDUP: '去重检测',
    CAPTION: 'AI 描述',
    BATCH_EMBED: '批量向量化',
  }
  return map[type] || type
}

function getTaskStatusText(status: string): string {
  const map: Record<string, string> = {
    PENDING: '等待中',
    RUNNING: '运行中',
    PAUSED: '已暂停',
    STOPPED: '已停止',
    COMPLETED: '已完成',
    FAILED: '失败',
  }
  return map[status] || status
}

function getTaskStatusClass(status: string): string {
  return status.toLowerCase()
}

// ===== Storage Management =====
const storageTab = ref('usage')
const storageInfo = ref<Record<string, unknown>>({})
const storageVolumes = computed(() =>
  (storageInfo.value.volumes ?? {}) as Record<string, { total: number; free: number; usable: number }>)
function volumeUsedPercent(total: number, free: number) {
  return total > 0 ? Math.min(100, Math.max(0, Math.round((1 - free / total) * 100))) : 0
}

async function loadStorageInfo() {
  try {
    const { data } = await settingApi.getStorageInfo()
    storageInfo.value = data
  } catch { /* ignore */ }
}

// ===== System Info =====
const systemInfo = ref<Record<string, unknown>>({})

async function loadSystemInfo() {
  try {
    const { data } = await settingApi.getSystemInfo()
    systemInfo.value = data
  } catch { /* ignore */ }
}

async function refreshSystemInfo() {
  await Promise.all([loadSystemInfo(), loadStorageInfo()])
}

const systemStorageFolders = computed(() => [
  { name: '照片原图', path: storageInfo.value.photosDir, size: storageInfo.value.photosSize },
  { name: '缩略图', path: storageInfo.value.thumbsDir, size: storageInfo.value.thumbsSize },
  { name: '采集暂存', path: storageInfo.value.crawlDir, size: storageInfo.value.crawlSize },
  { name: 'AI 模型', path: storageInfo.value.modelDir, size: storageInfo.value.modelsSize },
])
</script>

<template>
  <div class="settings-view">
    <div class="page-header">
      <div>
        <h1 class="page-title">系统设置</h1>
        <p class="page-subtitle">管理您的相册配置</p>
      </div>
    </div>

    <div class="settings-layout">
        <el-menu class="settings-nav" :default-active="activeSection" aria-label="设置导航" @select="(key: string) => activeSection = key">
          <el-menu-item-group v-for="group in navGroups" :key="group.label" :title="group.label">
            <el-menu-item v-for="item in group.items" :key="item.key" :index="item.key">
              <span class="settings-nav-icon">{{ item.icon }}</span>
              <span>{{ item.label }}</span>
            </el-menu-item>
          </el-menu-item-group>
        </el-menu>

      <!-- Right content -->
      <main class="settings-content">
        <!-- ====== 个人设置 ====== -->
        <div v-if="activeSection === 'profile'" class="content-panel">
          <PersonalSettingsPanel />
        </div>

        <div v-if="activeSection === 'display'" class="content-panel">
          <DisplaySettingsPanel />
        </div>

        <div v-if="activeSection === 'crawler-display'" class="content-panel">
          <CrawlerDisplaySettingsPanel />
        </div>

        <!-- ====== 主题风格 ====== -->
        <div v-if="activeSection === 'general'" class="content-panel">
          <ThemeSettingsPanel />
        </div>

        <div v-if="activeSection === 'favicon'" class="content-panel">
          <SiteFaviconSettingsPanel />
        </div>

        <div v-if="activeSection === 'proxy' && isCurrentUserAdmin" class="content-panel"><CrawlerSettingsPanel proxies-only /></div>
        <div v-if="activeSection === 'crawler' && isCurrentUserAdmin" class="content-panel">
          <CrawlerSettingsPanel />
        </div>

        <!-- ====== 用户管理 ====== -->
        <div v-if="activeSection === 'users'" class="content-panel user-management">
          <div class="user-management-header">
            <div class="user-management-title">
              <span class="section-icon"><el-icon><UserFilled /></el-icon></span>
              <div>
                <h2>用户管理</h2>
                <p>管理家庭成员的账户、访问状态与登录凭据。</p>
              </div>
            </div>
            <el-button class="add-user-button" type="primary" :icon="Plus" @click="showUserDialog = true">新增用户</el-button>
          </div>
          <div class="user-summary" aria-label="用户统计">
            <div><strong>{{ users.length }}</strong><span>全部用户</span></div>
            <div><strong>{{ enabledUserCount }}</strong><span>当前启用</span></div>
            <div><strong>{{ users.length - enabledUserCount }}</strong><span>已停用</span></div>
          </div>
          <div class="panel-card user-table-card">
            <el-table :data="users" class="user-table" empty-text="暂无用户">
              <el-table-column prop="username" label="用户" min-width="180">
                <template #default="{ row }">
                  <div class="user-identity">
                    <span class="user-initial" :class="{ admin: row.role === 'ADMIN' }">{{ userInitial(row) }}</span>
                    <div><strong>{{ row.nickname || row.username }}</strong><small>@{{ row.username }}</small></div>
                  </div>
                </template>
              </el-table-column>
              <el-table-column label="角色" width="110">
                <template #default="{ row }"><span class="user-badge role" :class="{ admin: row.role === 'ADMIN' }">{{ row.role === 'ADMIN' ? '管理员' : '普通用户' }}</span></template>
              </el-table-column>
              <el-table-column label="状态" width="105">
                <template #default="{ row }"><span class="user-badge status" :class="row.enabled ? 'enabled' : 'disabled'"><i />{{ row.enabled ? '已启用' : '已停用' }}</span></template>
              </el-table-column>
              <el-table-column label="创建时间" min-width="165">
                <template #default="{ row }"><span class="cell-date">{{ formatDate(row.createdAt) }}</span></template>
              </el-table-column>
              <el-table-column label="最后登录" min-width="165">
                <template #default="{ row }"><span class="cell-date">{{ formatDate(row.lastLoginAt) }}</span></template>
              </el-table-column>
              <el-table-column label="操作" min-width="270" align="right" header-align="right">
                <template #default="{ row }">
                  <div class="user-actions">
                    <el-button class="user-action-button" :icon="Key" @click="resetPassword(row.id)">重置密码</el-button>
                    <el-button class="user-action-button" :class="row.enabled ? 'warning' : 'success'" :icon="row.enabled ? Lock : Unlock" @click="toggleEnabled(row.id)">{{ row.enabled ? '停用' : '启用' }}</el-button>
                    <el-button class="user-action-button danger" :icon="Delete" @click="deleteUser(row.id, row.username)">删除</el-button>
                  </div>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </div>

        <!-- ====== 扫描文件夹 ====== -->
        <div v-if="activeSection === 'folders'" class="content-panel folder-settings">
          <div class="panel-header-row">
            <h2 class="folder-settings-title">扫描文件夹</h2>
            <div class="folder-toolbar">
              <el-button type="primary" :icon="Plus" @click="openFolderDialog">添加目录</el-button>
              <el-button @click="scanAll">扫描全部</el-button>
            </div>
          </div>
          <div v-for="f in folders" :key="f.id" class="panel-card folder-card">
            <div class="folder-header">
              <div>
                <strong>{{ f.name }}</strong>
                <span class="folder-status" :class="f.scanStatus.toLowerCase()">{{ f.scanStatus }}</span>
              </div>
              <div class="folder-actions">
                <el-button link class="ep-control action-link" @click="toggleFolderEnabled(f.id)">{{ f.enabled ? '禁用' : '启用' }}</el-button>
                <el-button link class="ep-control action-link" @click="toggleFolderHidden(f.id)">{{ f.hidden ? '显示' : '隐藏' }}</el-button>
                <el-button link class="ep-control action-link" @click="scanFolder(f.id)">扫描</el-button>
                <el-button link type="danger" class="ep-control action-link danger" @click="deleteFolder(f.id, f.name)">删除</el-button>
              </div>
            </div>
            <div class="folder-info-grid">
              <div><span class="info-label">路径</span><code>{{ f.path }}</code></div>
              <div v-if="f.description" class="folder-description"><span class="info-label">描述</span><span>{{ f.description }}</span></div>
              <div><span class="info-label">照片数</span><span>{{ f.photoCount }}</span></div>
              <div><span class="info-label">启用</span><span>{{ f.enabled ? '是' : '否' }}</span></div>
              <div><span class="info-label">隐藏</span><span>{{ f.hidden ? '是' : '否' }}</span></div>
              <div><span class="info-label">上次扫描</span><span>{{ formatDate(f.lastScanAt) }}</span></div>
            </div>
            <div v-if="f.scanStatus === 'SCANNING'" class="scan-progress-bar">
              <div class="progress-fill" :style="{ width: f.scanProgress + '%' }"></div>
            </div>
            <div v-if="f.errorMessage" class="folder-error">{{ f.errorMessage }}</div>
          </div>
          <el-empty v-if="folders.length === 0" class="folder-empty" description="暂无扫描文件夹，请添加 NAS 目录" :image-size="64" />
        </div>

        <!-- ====== 模型管理 ====== -->
        <div v-if="activeSection === 'models'" class="content-panel">
          <div class="panel-card model-root-card">
            <div class="model-root-info">
              <span class="label-text">模型根目录</span>
              <code class="model-root-path">{{ modelRoot }}</code>
            </div>
          </div>

          <!-- Tab switcher -->
          <el-segmented v-model="modelViewMode" :options="[
            { label: '本地模型', value: 'local' },
            { label: '在线下载', value: 'online' },
            { label: `下载任务${downloadTasks.length ? `（${downloadTasks.length}）` : ''}`, value: 'downloads' },
          ]" aria-label="模型管理分类" />
          <CaptionPromptTest v-model:show="promptTestVisible" :model="promptTestModel"
            :prompt="testPromptValue" :default-prompt="['blip', 'blip_base'].includes(promptTestModel) ? '' : defaultDetailedPrompt" @select="selectTestPrompt" />

          <!-- Local Models Tab -->
          <el-alert v-if="modelLoadErrors.length" type="warning" :closable="false" :title="modelLoadErrors.join(' ')" />
          <el-button v-if="modelLoadErrors.length" :loading="modelLoading" @click="loadModels">重新读取模型</el-button>
          <div v-if="modelViewMode === 'local'" class="local-model-grid">
            <div v-for="item in modelCatalog" :id="'local-model-' + item.key" :key="item.key" class="panel-card model-type-card">
              <div class="model-type-header">
                <div class="model-type-info">
                  <strong>{{ item.label }}</strong>
                  <span class="model-default-name">{{ item.defaultModel }}</span>
                </div>
                <span class="model-type-status" :class="getModelStatusClass(item.key)">{{ getModelStatusText(item.key) }}</span>
              </div>
              <div v-if="item.modelName && onlineModels.some(model => model.modelName === item.modelName)" class="model-catalog-link">
                <span class="info-label">共用 {{ modelLabels[item.modelName] }}</span>
                <el-button link type="primary" size="small" @click="findOnlineModels(item)">查找在线模型</el-button>
              </div>
              <!-- Local path config for AI-service-supported models -->
              <template v-if="typeToAiName[item.key]">
                <div v-for="model in models.filter(m => m.name === typeToAiName[item.key])" :key="model.name" class="model-local-config">
                  <div class="model-path-row">
                    <label class="model-toggle"><el-switch v-model="model.enabled" size="small" /> 启用</label>
                    <el-input v-model.trim="model.path" class="model-path-input" size="small" placeholder="模型文件路径" clearable />
                  </div>
                  <div class="model-path-row">
                    <span class="info-label">运行设备</span>
                    <el-select v-model="model.device" size="small" aria-label="运行设备" placeholder="自动（优先 GPU）" style="width: 155px">
                      <el-option label="自动（优先 GPU）" value="auto" />
                      <el-option label="CPU" value="cpu" />
                      <el-option v-if="model.name !== 'ocr'" label="GPU" value="gpu" />
                    </el-select>
                  </div>
                  <div class="model-config-footer">
                    <div class="model-meta-row">
                      <span v-if="model.loaded" class="model-meta-tag ok">已加载</span>
                      <span v-else-if="model.exists" class="model-meta-tag">文件存在</span>
                      <span v-else class="model-meta-tag warn">文件不存在</span>
                      <span v-if="model.error" class="model-meta-tag err">{{ model.error }}</span>
                    </div>
                    <div class="model-actions">
                      <el-button type="primary" size="small" :loading="modelLoading" @click="saveModel(model)">保存并加载</el-button>
                      <el-button size="small" :disabled="modelLoading || !model.enabled" @click="reloadModel(model)">重新加载</el-button>
                      <el-button v-if="['qwen_caption', 'qwen_abliterated', 'gemma_caption', 'blip', 'blip_base', 'ocr', 'yolo', 'insightface', 'clip', 'clip_large'].includes(model.name)"
                        size="small" @click="openPromptTest(model.name as TestableCaptionModel)">测试</el-button>
                    </div>
                  </div>
                </div>
              </template>
              <div v-else class="model-not-supported-hint">
                <span class="info-label">{{ item.key === 'duplicate_detection' ? '重复照片检测使用内置哈希，无需安装模型' : '此功能暂未接入，下载模型不会启用此功能' }}</span>
              </div>
            </div>
          </div>

          <!-- Online Catalog Tab -->
          <div v-if="modelViewMode === 'online'">
            <div v-if="isCurrentUserAdmin" class="panel-card">
              <strong>模型下载代理</strong>
              <p class="info-label">可选择已启用的系统代理。设置对新开始、继续或重试的下载生效。</p>
              <el-select
                aria-label="模型下载代理"
                :model-value="modelDownloadProxyId"
                :loading="modelDownloadProxyLoading || modelDownloadProxySaving"
                :disabled="!modelDownloadProxyReady || modelDownloadProxySaving"
                style="width: 100%; max-width: 320px"
                @change="(value: number) => saveModelDownloadProxy(value)"
              >
                <el-option label="部署默认配置" :value="0" />
                <el-option
                  v-if="modelDownloadProxyId && !modelDownloadProxyOptions.some(option => option.id === modelDownloadProxyId)"
                  label="已选代理不可用"
                  :value="modelDownloadProxyId"
                  disabled
                />
                <el-option v-for="option in modelDownloadProxyOptions" :key="option.id" :label="`${option.name} · ${option.type || 'HTTP'}`" :value="option.id" />
              </el-select>
              <el-button link type="primary" @click="activeSection = 'proxy'">系统代理配置</el-button>
              <template v-if="modelMihomo">
                <p class="info-label">选择节点组后，可以自动切换或固定使用一个节点。共享节点组的切换会影响使用同一 Selector 的采集任务。</p>
                <el-space wrap>
                  <span>节点组</span>
                  <el-select aria-label="模型下载节点组" :model-value="modelNodeGroupId" placeholder="选择节点组"
                    :disabled="modelDownloadProxyLoading || modelDownloadProxySaving" style="width: 220px"
                    @change="(value: number) => saveModelDownloadProxy(modelDownloadProxyId, value)">
                    <el-option label="沿用 Mihomo 当前规则" :value="0" />
                    <el-option v-if="modelNodeGroupId && !modelNodeGroup" label="已选节点组不可用" :value="modelNodeGroupId" disabled />
                    <el-option v-for="group in modelNodeGroups" :key="group.id" :label="group.name" :value="group.id" />
                  </el-select>
                  <el-button @click="modelNodeManagerOpen = true">管理节点组</el-button>
                  <span>下载节点</span>
                  <el-select aria-label="模型下载节点" :model-value="modelNodeGroup ? modelDownloadNode : undefined"
                    placeholder="请先选择节点组" :disabled="!modelNodeGroup || modelDownloadProxyLoading || modelDownloadProxySaving" style="width: 240px"
                    @change="(value: string) => saveModelDownloadProxy(modelDownloadProxyId, modelNodeGroupId, value)">
                    <el-option label="自动切换节点" value="" />
                    <el-option v-if="modelDownloadNode && !modelNodeGroup?.nodes.includes(modelDownloadNode)"
                      label="已选节点不可用" :value="modelDownloadNode" disabled />
                    <el-option v-for="node in modelNodeGroup?.nodes" :key="node" :label="node" :value="node" />
                  </el-select>
                </el-space>
                <p v-if="modelNodeGroupsError" class="download-error-msg">节点组加载失败。<el-button link @click="loadModelDownloadProxy">重试加载</el-button></p>
                <p v-else-if="!modelDownloadProxyLoading && !modelNodeGroups.length" class="info-label">此代理还没有保存的节点组。点击「管理节点组」新增，再回到这里选择。</p>
                <p v-else-if="!modelNodeGroupId" class="info-label">当前使用 Mihomo 规则。选中节点组后才会由下载任务切换节点。</p>
                <el-dialog v-model="modelNodeManagerOpen" append-to-body destroy-on-close title="模型下载代理节点组"
                  width="min(960px, 96vw)" @closed="loadModelDownloadProxy">
                  <SystemMihomoNodesPanel :key="modelMihomo.id" :proxy="modelMihomo" />
                </el-dialog>
              </template>
            </div>
            <div v-if="onlineCapability" class="model-catalog-link">
              <span>{{ onlineCapability.label }}可用的在线模型</span>
              <el-button link type="primary" @click="onlineCapability = null">查看全部</el-button>
            </div>
            <div class="online-models-grid">
              <div v-for="om in visibleOnlineModels" :key="om.id" class="panel-card online-model-card">
                <div class="online-model-top">
                  <div class="online-model-name-row">
                    <strong>{{ om.name }}</strong>
                  </div>
                  <span v-if="getOnlineModelState(om)" class="model-type-status installed">{{ getOnlineModelState(om) }}</span>
                </div>
                <div class="model-uses">
                  <span class="info-label">可用于</span>
                  <span v-for="item in supportedTypes(om.modelName)" :key="item.key" class="online-model-type-tag">{{ item.label }}</span>
                </div>
                <p v-if="getConfiguredModel(om.modelName)?.path" class="model-current-path">
                  <span class="info-label">该功能组当前路径</span>
                  <code>{{ getConfiguredModel(om.modelName)?.path }}</code>
                </p>
                <div class="online-model-meta">
                  <div><span class="info-label">版本</span><span>v{{ om.version }}</span></div>
                  <div><span class="info-label">大小</span><span>{{ getOnlineModelSize(om) }}</span></div>
                  <div><span class="info-label">设备</span><span>{{ om.device }}</span></div>
                  <div><span class="info-label">精度</span><span>{{ om.precision }}</span></div>
                  <div><span class="info-label">性能</span><span>{{ om.performance }}</span></div>
                  <div><span class="info-label">来源</span><span class="source-text">{{ om.source }}</span></div>
                </div>
                <!-- Active download progress -->
                <div v-if="getActiveDownloadForModel(om.id)" class="online-download-progress">
                  <div class="download-progress-bar">
                    <div class="progress-fill" :style="{ width: getActiveDownloadForModel(om.id)!.progress + '%' }"></div>
                  </div>
                  <div class="download-progress-meta">
                    <span>{{ getActiveDownloadForModel(om.id)!.progress }}%</span>
                    <span>{{ formatSize(getActiveDownloadForModel(om.id)!.downloadedSize) }} / {{ formatSize(getActiveDownloadForModel(om.id)!.totalSize) }}</span>
                  </div>
                  <div class="download-progress-actions">
                    <el-button link v-if="getActiveDownloadForModel(om.id)!.status === 'DOWNLOADING' || getActiveDownloadForModel(om.id)!.status === 'PENDING'" class="ep-control action-link" @click="pauseDownload(getActiveDownloadForModel(om.id)!.taskId)">暂停</el-button>
                    <el-button link v-if="getActiveDownloadForModel(om.id)!.status === 'PAUSED'" class="ep-control action-link" @click="resumeDownload(getActiveDownloadForModel(om.id)!.taskId)">继续</el-button>
                    <el-button link type="danger" class="ep-control action-link danger" @click="cancelDownload(getActiveDownloadForModel(om.id)!.taskId)">取消</el-button>
                  </div>
                </div>
                <!-- Download button -->
                <div v-else class="online-model-actions">
                  <el-button @click="viewLocalModel(om)">查看本地配置</el-button>
                  <el-button v-if="isActivatingModel(om.id)" type="primary" loading>正在启用</el-button>
                  <el-button v-else-if="canActivateOnlineModel(om)" type="primary" :disabled="modelActivationBusy"
                    @click="setCurrentModel(getReadyDownload(om.id)!.taskId)">设为当前模型</el-button>
                  <el-button v-else-if="!isConfiguredOnlineModel(om)" type="primary" @click="startDownload(om)">下载</el-button>
                </div>
                <p v-if="getReadyDownload(om.id)?.errorMessage" class="download-error-msg">{{ getReadyDownload(om.id)?.errorMessage }}</p>
              </div>
            </div>
          </div>

          <!-- Download Tasks Tab -->
          <div v-if="modelViewMode === 'downloads'">
            <div v-if="downloadTasks.length === 0" class="empty-text">暂无下载任务</div>
            <div v-for="task in downloadTasks" :key="task.taskId" class="panel-card download-task-card">
              <div class="download-task-header">
                <div>
                  <strong>{{ task.modelName }}</strong>
                  <span class="download-task-type">{{ modelCatalog.find(item => item.key === task.typeKey)?.label || task.typeKey }}</span>
                </div>
                <span class="download-status-badge" :class="getDownloadStatusClass(task.status)">{{ getDownloadStatusText(task.status) }}</span>
              </div>
              <div class="download-progress-bar">
                <div class="progress-fill" :style="{ width: task.progress + '%' }"></div>
              </div>
              <div class="download-task-meta">
                <span>{{ task.progress }}%</span>
                <span>{{ formatSize(task.downloadedSize) }} / {{ formatSize(task.totalSize) }}</span>
                <span v-if="task.status === 'DOWNLOADING'">{{ formatDownloadSpeed(task) }}</span>
                <span v-if="task.status === 'DOWNLOADING'">剩余 {{ formatEta(task) }}</span>
                <span v-if="task.activeNode">Mihomo 节点 {{ task.activeNode }}</span>
              </div>
              <div v-if="task.errorMessage" class="download-error-msg">{{ task.errorMessage }}</div>
              <details v-if="task.nodeEvents?.length" open>
                <summary>节点尝试记录</summary>
                <ul>
                  <li v-for="(event, index) in task.nodeEvents" :key="index">
                    {{ event.node }} · {{ { SELECTING: '正在选择', SELECTED: '已选择，开始下载', FAILED: '失败' }[event.status] }}
                    <span v-if="event.message"> · {{ event.message }}</span>
                  </li>
                </ul>
              </details>
              <div class="download-task-actions">
                <el-button link v-if="task.status === 'DOWNLOADING' || task.status === 'PENDING'" class="ep-control action-link" @click="pauseDownload(task.taskId)">暂停</el-button>
                <el-button link v-if="task.status === 'PAUSED'" class="ep-control action-link" @click="resumeDownload(task.taskId)">继续</el-button>
                <el-button link v-if="task.status === 'FAILED' || task.status === 'CANCELLED'" class="ep-control action-link" @click="retryDownload(task.taskId)">重试</el-button>
                <el-button link type="danger" v-if="!['COMPLETED', 'INSTALLING', 'INSTALLED'].includes(task.status)" class="ep-control action-link danger" @click="cancelDownload(task.taskId)">取消</el-button>
                <el-button link v-if="task.status === 'INSTALLING' || submittingActivation === task.taskId" loading>正在启用</el-button>
                <el-button link v-else-if="task.status === 'COMPLETED'" :disabled="modelActivationBusy" class="ep-control action-link" @click="setCurrentModel(task.taskId)">设为当前模型</el-button>
              </div>
            </div>
          </div>
        </div>

        <!-- ====== 标签管理 ====== -->
        <div v-if="activeSection === 'tags'" class="content-panel">
          <div class="panel-header-row">
            <el-button type="primary" @click="showTagDialog = true">+ 新建标签</el-button>
          </div>
          <div class="panel-card">
            <el-input v-model="tagSearchQuery" class="tag-search-input" placeholder="搜索标签..." clearable />
            <div v-for="t in tags.filter(tg => !tagSearchQuery || tg.name.toLowerCase().includes(tagSearchQuery.toLowerCase()))" :key="t.id" class="tag-row">
              <div class="tag-color-dot" :style="{ background: t.color || '#0a84ff' }"></div>
              <span class="tag-name">{{ t.name }}</span>
              <span v-if="t.description" class="tag-desc-text">{{ t.description }}</span>
              <span class="tag-photo-count">{{ t.photoCount }} 张</span>
              <el-color-picker :model-value="t.color || '#0a84ff'" :predefine="presetColors" :aria-label="`设置标签 ${t.name} 的颜色`" @change="(color: string | null) => color && updateTagColor(t, color)" />
              <el-button link class="ep-control action-link" @click="openEditTagDialog(t)">编辑</el-button>
              <el-button link type="danger" class="ep-control action-link danger" @click="deleteTag(t.id, t.name, t.photoCount)">删除</el-button>
            </div>
            <div v-if="tags.length === 0" class="empty-text">暂无标签</div>
          </div>
        </div>

        <!-- ====== 照片与视频 ====== -->
        <div v-if="activeSection === 'photos'" class="content-panel">
          <div class="panel-card">
            <div class="setting-row">
              <div class="setting-info">
                <span class="label-text">文件命名规则</span>
                <span class="label-desc">上传照片时按此规则重命名文件</span>
              </div>
              <el-select v-model="namingRule" class="setting-select" @change="handleNamingRuleChange">
                <el-option v-for="opt in namingOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
              </el-select>
            </div>
          </div>
        </div>

        <!-- ====== 时间线设置 ====== -->
        <div v-if="activeSection === 'timeline'" class="content-panel">
          <div class="panel-card">
            <div class="setting-info">
              <span class="label-text">时间线说明</span>
              <span class="label-desc">时间线页面只展示已添加到时间线的照片。在照片详情页或批量操作中可将照片添加到时间线。</span>
            </div>
          </div>
        </div>

        <section v-if="activeSection === 'ai-index'" class="content-panel" aria-label="AI 索引">
          <div class="panel-card">
            <div class="setting-info">
              <span class="label-text">Qwen 原版详细描述指令</span>
              <span class="label-desc">按当前账号保存，生成新的详细描述时生效。</span>
            </div>
            <el-input v-model="detailedPrompt" type="textarea" :rows="5" maxlength="2000" show-word-limit aria-label="Qwen 详细描述指令" />
            <el-space style="margin-top: 12px">
              <el-button type="primary" :loading="savingDetailedPrompt" @click="saveDetailedPrompt()">保存指令</el-button>
              <el-button :disabled="savingDetailedPrompt" @click="saveDetailedPrompt(true)">恢复默认</el-button>
              <el-button @click="openPromptTest('qwen_caption')">指令测试</el-button>
            </el-space>
          </div>
          <div class="panel-card">
            <div class="setting-info">
              <span class="label-text">Qwen 社区版详细描述指令</span>
              <span class="label-desc">按当前账号保存，生成社区版描述时生效。</span>
            </div>
            <el-input v-model="communityPrompt" type="textarea" :rows="5" maxlength="2000" show-word-limit aria-label="Qwen 社区版详细描述指令" />
            <el-space style="margin-top: 12px">
              <el-button type="primary" :loading="savingDetailedPrompt" @click="saveCommunityPrompt()">保存指令</el-button>
              <el-button :disabled="savingDetailedPrompt" @click="saveCommunityPrompt(true)">恢复默认</el-button>
              <el-button @click="openPromptTest('qwen_abliterated')">指令测试</el-button>
            </el-space>
          </div>
          <div class="panel-card">
            <div class="setting-info">
              <span class="label-text">Gemma 详细描述指令</span>
              <span class="label-desc">按当前账号保存，生成 Gemma 描述时生效。</span>
            </div>
            <el-input v-model="gemmaPrompt" type="textarea" :rows="5" maxlength="2000" show-word-limit aria-label="Gemma 详细描述指令" />
            <p>Gemma 索引会自动要求返回标签、简略描述、行为和完整描述的结构化结果；原始输出会保留。</p>
            <el-space style="margin-top: 12px">
              <el-button type="primary" :loading="savingDetailedPrompt" @click="saveGemmaPrompt()">保存指令</el-button>
              <el-button :disabled="savingDetailedPrompt" @click="saveGemmaPrompt(true)">恢复默认</el-button>
              <el-button @click="openPromptTest('gemma_caption')">指令测试</el-button>
            </el-space>
          </div>
          <CaptionPromptTest v-model:show="promptTestVisible" :model="promptTestModel"
            :prompt="testPromptValue" :default-prompt="['blip', 'blip_base'].includes(promptTestModel) ? '' : defaultDetailedPrompt" @select="selectTestPrompt" />
          <div class="panel-card">
            <div class="setting-info">
              <span class="label-text">补建照片索引</span>
              <span class="label-desc">
                选择要补建的阶段，可同时勾选多个描述模型。选择按账号保存；补建只处理所选阶段中缺失的索引。
              </span>
            </div>
            <p v-if="indexStagesLoading" class="info-label">正在读取当前账号的补建配置。</p>
            <el-button v-else-if="!indexStagesReady" link type="primary" @click="loadIndexStageSettings">
              读取补建配置失败，重试
            </el-button>
            <fieldset v-for="group in indexStageGroups" :key="group.label" class="ai-index-stage-group">
              <legend>{{ group.label }}</legend>
              <el-checkbox-group v-model="indexStages" :aria-label="group.label"
                :disabled="!indexStagesReady || indexingSubmitting || indexStagesSaving">
                <el-checkbox v-for="stage in group.stages" :key="stage" :value="stage"
                  :disabled="!enabledIndexStages.has(stage)">
                  {{ modelLabels[stage] }}{{ enabledIndexStages.has(stage) ? '' : '（不可用）' }}
                </el-checkbox>
              </el-checkbox-group>
            </fieldset>
            <div class="ai-index-actions">
              <el-button :loading="indexStagesSaving && !indexingSubmitting" :disabled="!indexStagesReady || indexingSubmitting"
                @click="saveIndexStages()">保存配置</el-button>
              <el-button type="primary" :loading="indexingSubmitting"
                :disabled="!indexStagesReady || indexStagesSaving || indexingRunning || !runnableIndexStages.length" @click="indexMissingPhotos">
                {{ indexingRunning ? '正在补建索引' : '补建 AI 索引' }}
              </el-button>
              <el-button link type="primary" @click="openIndexingTasks">查看任务与日志</el-button>
            </div>
            <div v-if="indexingJob" class="ai-index-status" aria-live="polite">
              <span>任务 #{{ indexingJob.taskId }} · {{ indexingJob.count }} 张照片 · {{ getTaskStatusText(indexingStatus?.status ?? 'PENDING') }}</span>
              <el-progress :percentage="indexingStatus?.progress ?? 0"
                :status="indexingStatus?.status === 'COMPLETED' ? 'success' : indexingStatus?.status === 'FAILED' ? 'exception' : undefined" />
            </div>
            <p v-else-if="indexingChecked" class="info-label" role="status">没有需要补建索引的照片。</p>
          </div>
          <div class="panel-card">
            <div class="setting-row">
              <div class="setting-info">
                <span class="label-text">人物聚合阈值</span>
                <span class="label-desc">控制同一人物的合并灵敏度</span>
              </div>
              <span class="threshold-badge">{{ (faceThreshold / 100).toFixed(2) }}</span>
            </div>
            <div class="slider-row">
              <el-slider v-model="faceThreshold" :min="20" :max="80" :step="5" @change="handleThresholdChange" />
            </div>
          </div>
          <div class="panel-card">
            <div class="setting-row">
              <div class="setting-info">
                <span class="label-text">搜索相似度阈值</span>
                <span class="label-desc">控制语义搜索结果相似度要求</span>
              </div>
              <span class="threshold-badge">{{ (searchThreshold / 100).toFixed(2) }}</span>
            </div>
            <div class="slider-row">
              <el-slider v-model="searchThreshold" :min="0" :max="100" :step="5" @change="handleSearchThresholdChange" />
            </div>
          </div>
        </section>

        <!-- ====== 任务与日志 ====== -->
        <div v-if="activeSection === 'tasks'" class="content-panel">
          <div class="panel-header-row">
            <el-button @click="loadTasks()">刷新</el-button>
          </div>
          <!-- Filter tabs -->
          <el-segmented v-model="taskFilter" :options="[
            { label: '全部', value: 'all' }, { label: '运行中', value: 'running' },
            { label: '已完成', value: 'completed' }, { label: '失败', value: 'failed' },
          ]" aria-label="任务状态筛选" />
          <div class="panel-card task-table-card">
            <el-table v-loading="taskLoading" :data="tasks" row-key="id" border stripe
              empty-text="暂无任务记录" aria-label="任务与日志">
              <el-table-column label="任务编号" width="96">
                <template #default="{ row }">#{{ row.id }}</template>
              </el-table-column>
              <el-table-column label="任务类型" min-width="130">
                <template #default="{ row }">{{ getTaskTypeText(row.type) }}</template>
              </el-table-column>
              <el-table-column label="状态" width="104">
                <template #default="{ row }">
                  <span class="task-log-status" :class="getTaskStatusClass(row.status)">{{ getTaskStatusText(row.status) }}</span>
                </template>
              </el-table-column>
              <el-table-column label="进度" min-width="126">
                <template #default="{ row }">
                  <el-progress v-if="row.status === 'RUNNING' || row.status === 'PENDING'" :percentage="row.progress" />
                  <span v-else>{{ row.progress > 0 ? row.progress + '%' : '—' }}</span>
                </template>
              </el-table-column>
              <el-table-column label="创建时间" min-width="165">
                <template #default="{ row }">{{ formatDate(row.createdAt) }}</template>
              </el-table-column>
              <el-table-column label="完成时间" min-width="165">
                <template #default="{ row }">{{ row.finishedAt ? formatDate(row.finishedAt) : '—' }}</template>
              </el-table-column>
              <el-table-column label="操作" min-width="184">
                <template #default="{ row }">
                  <el-button v-if="row.resultJson || row.type === 'INDEX'" link type="primary" @click="showTaskResult(row)">查看详情</el-button>
                  <el-button v-if="row.type === 'INDEX' && ['COMPLETED', 'FAILED', 'STOPPED'].includes(row.status)"
                    link type="primary" :disabled="controllingTask !== null" @click="retryTask(row)">重新执行</el-button>
                  <template v-if="canControlTask(row)">
                    <el-button v-if="row.status === 'PAUSED'" link type="primary" :disabled="controllingTask !== null" @click="controlTask(row, 'resume')">继续</el-button>
                    <el-button v-else link :disabled="controllingTask !== null" @click="controlTask(row, 'pause')">暂停</el-button>
                    <el-button link type="danger" :disabled="controllingTask !== null" @click="controlTask(row, 'stop')">停止</el-button>
                  </template>
                </template>
              </el-table-column>
            </el-table>
            <nav class="task-page-controls" aria-label="任务列表分页">
              <div class="task-page-buttons">
                <el-button :disabled="taskLoading || taskPage <= 1" @click="changeTaskPage(taskPage - 1)">上一页</el-button>
                <span aria-live="polite">第 {{ taskPage }} / {{ taskPageCount }} 页</span>
                <el-button :disabled="taskLoading || taskPage >= taskPageCount" @click="changeTaskPage(taskPage + 1)">下一页</el-button>
              </div>
              <el-select :model-value="taskPageSize" aria-label="每页任务数" class="task-page-size" @change="changeTaskPageSize">
                <el-option v-for="size in [10, 20, 50, 100]" :key="size" :label="`每页 ${size} 条`" :value="size" />
              </el-select>
              <span>共 {{ taskTotal }} 条</span>
            </nav>
          </div>
          <el-dialog v-model="taskResultVisible" append-to-body :title="taskResult ? '任务 #' + taskResult.id + ' 的详情' : '任务详情'"
            width="min(760px, 94vw)" class="index-task-dialog" @closed="closeTaskResult">
            <template v-if="taskResult?.type === 'INDEX'">
              <div class="index-result">
                <section class="index-summary">
                  <div class="index-summary-heading"><strong>{{ getTaskStatusText(taskResult.status) }}</strong><span>{{ taskResult.progress }}%</span></div>
                  <el-button v-if="['COMPLETED', 'FAILED', 'STOPPED'].includes(taskResult.status)" link type="primary"
                    :disabled="controllingTask !== null" @click="retryTask(taskResult)">重新执行</el-button>
                  <el-progress :percentage="taskResult.progress" :show-text="false" />
                  <div v-if="taskDetails.planned != null" class="index-counts">
                    <span>计划 <b>{{ taskDetails.planned }}</b> 张</span>
                    <span>已处理 <b>{{ taskDetails.processed ?? taskDetails.total ?? 0 }}</b> 张</span>
                    <span>成功 <b>{{ taskDetails.succeeded ?? 0 }}</b> 张</span>
                    <span>失败 <b>{{ taskDetails.failed ?? 0 }}</b> 张</span>
                  </div>
                  <p v-if="canControlTask(taskResult)" class="index-meta">暂停或停止会在当前处理阶段结束后生效，已保存的索引会保留。</p>
                  <p v-if="taskDetails.stage" class="index-meta">当前：{{ taskDetails.stage }} · 照片 #{{ taskDetails.photoId }} {{ taskDetails.filename }}</p>
                  <p v-if="taskDetails.updatedAt" class="index-meta">更新于 {{ formatDate(taskDetails.updatedAt) }}</p>
                </section>
                <section v-if="displayedTaskPhotoIds.length" class="index-result-section">
                  <h3>{{ selectedTaskPhotoIds.length ? '任务照片' : '当前处理照片' }}</h3>
                  <div v-loading="taskPhotosLoading" class="task-photo-grid">
                    <button v-for="(photo, index) in taskPhotos" :key="photo.id" type="button"
                      class="task-photo" :aria-label="`预览 ${photo.originalFilename || '照片 #' + photo.id}`" @click="openTaskPhoto(index)">
                      <img v-if="!hideImages && (photo.thumbnailUrl || photo.originalUrl)" :src="photo.thumbnailUrl || photo.originalUrl || ''" alt="" loading="lazy">
                      <span v-else>{{ hideImages ? '图片已隐藏' : '暂无预览' }}</span>
                      <small>{{ photo.originalFilename || '照片 #' + photo.id }}</small>
                    </button>
                  </div>
                  <el-pagination v-if="displayedTaskPhotoIds.length > 12" :current-page="taskPhotosPage" :page-size="12"
                    :total="displayedTaskPhotoIds.length" layout="prev, pager, next" @current-change="taskPhotosPage = $event" />
                  <p v-if="!taskPhotosLoading && taskPhotos.length < Math.min(12, displayedTaskPhotoIds.length - (taskPhotosPage - 1) * 12)" class="index-meta">部分照片已删除或无法读取。</p>
                </section>
                <section v-if="taskPhoto" class="index-result-section">
                  <h3>{{ canControlTask(taskResult) ? '当前照片已保存的识别结果' : '照片识别结果' }}</h3>
                  <p class="index-filename">{{ taskPhoto.originalFilename || '#' + taskPhoto.id }}</p>
                  <dl class="index-result-list">
                    <div><dt>分类标签</dt><dd>{{ taskPhoto.tags.filter(tag => tag.source === 'AI').map(tag => tag.confidence == null ? tag.name : tag.name + ' (' + Math.round(tag.confidence * 100) + '%)').join('、') || '无' }}</dd></div>
                    <div><dt>人脸与人物</dt><dd>{{ taskPhoto.faceCount ?? '—' }} 张人脸 · {{ taskPhoto.people.map(person => person.name || '未命名人物 #' + person.id).join('、') || '无已关联人物' }}</dd></div>
                    <div><dt>基础描述</dt><dd>{{ taskPhoto.baseCaptionZh || taskPhoto.baseCaption || '无' }}</dd></div>
                    <div><dt>高级描述</dt><dd>{{ taskPhoto.aiCaptionZh || taskPhoto.aiCaption || '无' }}</dd></div>
                    <div><dt>Qwen 原版详细描述</dt><dd>{{ taskPhoto.detailedCaption || '无' }}</dd></div>
                    <div><dt>Qwen 社区版详细描述</dt><dd>{{ taskPhoto.detailedCaptionAbliterated || '无' }}</dd></div>
                    <div><dt>Gemma 简略描述</dt><dd>{{ taskPhoto.gemmaSummary || '无' }}</dd></div>
                    <div><dt>Gemma 行为</dt><dd>{{ taskPhoto.gemmaBehavior || '无' }}</dd></div>
                    <div><dt>Gemma 完整描述</dt><dd>{{ taskPhoto.gemmaDescription || '无' }}</dd></div>
                    <div v-if="taskPhoto.gemmaParseStatus === 'INVALID'"><dt>Gemma 提取状态</dt><dd>未能识别结构化结果，已保留原文，请调整指令后重试。</dd></div>
                    <div><dt>Gemma 原始输出</dt><dd>{{ taskPhoto.detailedCaptionGemma || '无' }}</dd></div>
                    <div><dt>OCR 文字</dt><dd>{{ taskPhoto.ocrText || '无' }}</dd></div>
                  </dl>
                </section>
                <details v-if="Object.keys(taskDetails.stages ?? {}).length" class="index-stages">
                  <summary>索引阶段 <span>{{ Object.keys(taskDetails.stages).length }} 项</span></summary>
                  <div class="index-stage-list">
                    <div v-for="(status, key) in taskDetails.stages" :key="String(key)" class="index-stage">
                      <span>{{ stageLabels[String(key)] ?? key }}</span>
                      <span>{{ stageStatusLabels[String(status)] ?? status }}</span>
                    </div>
                  </div>
                </details>
              <p v-if="taskPhotoError">无法读取照片的识别结果。</p>
              <p v-if="taskDetails.error">错误：{{ taskDetails.error }}</p>
              <pre v-if="taskDetails.failures?.length" class="task-log-result">{{ JSON.stringify(taskDetails.failures, null, 2) }}</pre>
              <p v-if="taskDetails.failuresTruncated">仅显示前 100 条失败记录。</p>
              </div>
            </template>
            <pre v-else class="task-log-result">{{ taskResult?.resultJson }}</pre>
          </el-dialog>
          <PhotoViewer v-model:show="taskPhotoViewer" :photos="taskPhotos" :initial-index="taskPhotoViewerIndex" />
        </div>

        <!-- ====== 存储管理 ====== -->
        <div v-if="activeSection === 'storage'" class="content-panel">
          <el-tabs v-model="storageTab" aria-label="存储管理">
            <el-tab-pane label="存储占用" name="usage">
              <div class="panel-header-row">
                <el-button @click="loadStorageInfo()">刷新</el-button>
              </div>
              <!-- Storage breakdown -->
              <div class="panel-card">
                <div class="setting-info" style="margin-bottom: 14px;">
                  <span class="label-text">存储占用</span>
                  <span class="label-desc">应用管理的文件大小，包含图库原图、缩略图、采集暂存和模型</span>
                </div>
                <div class="storage-breakdown">
                  <div class="storage-item">
                    <span class="storage-label">图库原图</span>
                    <span class="storage-value">{{ formatSize(storageInfo.photosSize as number || 0) }}</span>
                  </div>
                  <div class="storage-item">
                    <span class="storage-label">缩略图</span>
                    <span class="storage-value">{{ formatSize(storageInfo.thumbsSize as number || 0) }}</span>
                  </div>
                  <div class="storage-item">
                    <span class="storage-label">网站采集</span>
                    <span class="storage-value">{{ formatSize(storageInfo.crawlSize as number || 0) }}</span>
                  </div>
                  <div class="storage-item">
                    <span class="storage-label">模型文件</span>
                    <span class="storage-value">{{ formatSize(storageInfo.modelsSize as number || 0) }}</span>
                  </div>
                  <div class="storage-item total">
                    <span class="storage-label">总占用</span>
                    <span class="storage-value">{{ formatSize(storageInfo.totalStorageSize as number || 0) }}</span>
                  </div>
                </div>
              </div>
              <!-- Disk space -->
              <div class="panel-card">
                <div class="setting-info" style="margin-bottom: 14px;">
                  <span class="label-text">NAS 磁盘空间</span>
                  <span class="label-desc">按存储目录所在的卷显示。同一卷上的目录会显示相同容量。</span>
                </div>
                <p v-if="!Object.keys(storageVolumes).length">暂未获取到磁盘容量</p>
                <div v-for="(volume, label) in storageVolumes" :key="label" style="margin: 14px 0">
                  <strong>{{ label }}</strong>
                  <el-progress :percentage="volumeUsedPercent(volume.total, volume.free)" />
                  <div class="disk-usage-meta">
                    <span>已用 {{ formatSize(volume.total - volume.free) }}</span>
                    <span>可用 {{ formatSize(volume.usable) }}</span>
                    <span>总容量 {{ formatSize(volume.total) }}</span>
                  </div>
                </div>
              </div>
            </el-tab-pane>
            <el-tab-pane label="存储路径" name="paths">
              <!-- Directory paths -->
              <div class="panel-card">
                <div class="setting-info" style="margin-bottom: 12px;">
                  <span class="label-text">存储路径</span>
                </div>
                <div class="storage-path-list">
                  <div class="storage-path-item">
                    <span class="info-label">照片目录</span>
                    <code>{{ storageInfo.photosDir }}</code>
                  </div>
                  <div class="storage-path-item">
                    <span class="info-label">缩略图目录</span>
                    <code>{{ storageInfo.thumbsDir }}</code>
                  </div>
                  <div class="storage-path-item">
                    <span class="info-label">采集暂存目录</span>
                    <code>{{ storageInfo.crawlDir }}</code>
                  </div>
                  <div class="storage-path-item">
                    <span class="info-label">模型目录</span>
                    <code>{{ storageInfo.modelDir }}</code>
                  </div>
                </div>
              </div>
            </el-tab-pane>
            <el-tab-pane v-if="isCurrentUserAdmin" label="存储位置与迁移" name="migration" lazy>
              <StorageMigrationPanel @migrated="loadStorageInfo" />
            </el-tab-pane>
          </el-tabs>
        </div>

        <!-- ====== 系统信息 ====== -->
        <div v-if="activeSection === 'system'" class="content-panel">
          <div class="panel-header-row">
            <el-button @click="refreshSystemInfo()">刷新</el-button>
          </div>
          <!-- App info -->
          <div class="panel-card">
            <div class="info-grid">
              <div class="info-item"><span class="info-label">系统版本</span><span>{{ systemInfo.appName }} v{{ systemInfo.appVersion }}</span></div>
              <div class="info-item"><span class="info-label">操作系统</span><span>{{ systemInfo.osName }} {{ systemInfo.osVersion }} ({{ systemInfo.osArch }})</span></div>
              <div class="info-item"><span class="info-label">Java 版本</span><span>{{ systemInfo.javaVersion }}</span></div>
              <div class="info-item"><span class="info-label">CPU 核心</span><span>{{ systemInfo.availableProcessors }} 核</span></div>
            </div>
          </div>
          <!-- Memory -->
          <div class="panel-card">
            <div class="setting-info" style="margin-bottom: 12px;">
              <span class="label-text">JVM 内存</span>
            </div>
            <div class="disk-usage-bar">
              <div class="disk-used" :style="{ width: (((systemInfo.jvmUsedMemory as number) / (systemInfo.jvmMaxMemory as number)) * 100).toFixed(1) + '%' }"></div>
            </div>
            <div class="disk-usage-meta">
              <span>已用: {{ formatSize(systemInfo.jvmUsedMemory as number || 0) }}</span>
              <span>已分配: {{ formatSize(systemInfo.jvmTotalMemory as number || 0) }}</span>
              <span>最大: {{ formatSize(systemInfo.jvmMaxMemory as number || 0) }}</span>
            </div>
          </div>
          <!-- Application directory usage -->
          <div class="panel-card">
            <div class="setting-info" style="margin-bottom: 12px;">
              <span class="label-text">应用文件夹占用</span>
              <small class="folder-usage-total">合计 {{ formatFolderSize(storageInfo.totalStorageSize as number || 0) }}</small>
            </div>
            <div class="app-folder-usage-list">
              <div v-for="folder in systemStorageFolders" :key="folder.name" class="app-folder-usage-item">
                <div><strong>{{ folder.name }}</strong><code>{{ folder.path || '目录未配置' }}</code></div>
                <span>{{ formatFolderSize(folder.size) }}</span>
              </div>
            </div>
          </div>
          <!-- Database -->
          <div class="panel-card">
            <div class="setting-info" style="margin-bottom: 12px;">
              <span class="label-text">数据库</span>
            </div>
            <div class="info-grid">
              <div class="info-item"><span class="info-label">类型</span><span>{{ systemInfo.databaseType }}</span></div>
              <div class="info-item"><span class="info-label">连接地址</span><code style="font-size: 12px;">{{ systemInfo.databaseUrl }}</code></div>
            </div>
          </div>
          <!-- Data statistics -->
          <div class="panel-card">
            <div class="setting-info" style="margin-bottom: 12px;">
              <span class="label-text">数据统计</span>
            </div>
            <div class="stats-grid">
              <div class="stat-item"><span class="stat-value">{{ systemInfo.photoCount }}</span><span class="stat-label">照片</span></div>
              <div class="stat-item"><span class="stat-value">{{ systemInfo.folderCount }}</span><span class="stat-label">扫描目录</span></div>
              <div class="stat-item"><span class="stat-value">{{ systemInfo.tagCount }}</span><span class="stat-label">标签</span></div>
              <div class="stat-item"><span class="stat-value">{{ systemInfo.personCount }}</span><span class="stat-label">人物</span></div>
            </div>
          </div>
          <!-- AI Service -->
          <div class="panel-card">
            <div class="setting-info" style="margin-bottom: 12px;">
              <span class="label-text">AI 服务</span>
            </div>
            <div class="info-grid">
              <div class="info-item">
                <span class="info-label">状态</span>
                <span class="ai-status-badge" :class="systemInfo.aiServiceStatus === 'healthy' ? 'healthy' : 'offline'">
                  {{ systemInfo.aiServiceStatus === 'healthy' ? '● 在线' : '● 离线' }}
                </span>
              </div>
              <div class="info-item"><span class="info-label">服务地址</span><code style="font-size: 12px;">{{ systemInfo.aiServiceUrl }}</code></div>
              <div v-if="systemInfo.aiServiceError" class="info-item"><span class="info-label">错误</span><span style="color: var(--danger); font-size: 12px;">{{ systemInfo.aiServiceError }}</span></div>
            </div>
          </div>
        </div>
      </main>
    </div>

    <!-- User dialog -->
    <el-dialog append-to-body v-model="showUserDialog" class="user-create-dialog" title="新增用户" width="440px" align-center>
      <p class="dialog-intro">创建一个新的家庭成员账户，并设置其访问权限。</p>
      <el-form label-position="top">
        <el-form-item label="用户名"><el-input v-model="newUser.username" placeholder="用户名" /></el-form-item>
        <el-form-item label="密码"><el-input v-model="newUser.password" type="password" show-password placeholder="密码" /></el-form-item>
        <el-form-item label="昵称"><el-input v-model="newUser.nickname" placeholder="昵称（可选）" /></el-form-item>
        <el-form-item label="角色"><el-select v-model="newUser.role" style="width:100%"><el-option label="普通用户" value="USER" /><el-option label="管理员" value="ADMIN" /></el-select></el-form-item>
      </el-form>
      <template #footer><el-button @click="showUserDialog = false">取消</el-button><el-button type="primary" :icon="Plus" @click="createUser">创建用户</el-button></template>
    </el-dialog>

    <!-- Tag dialog -->
    <el-dialog append-to-body v-model="showTagDialog" title="新建标签" width="420px">
      <el-form label-position="top">
        <el-form-item label="标签名称"><el-input v-model="newTag.name" placeholder="标签名称" /></el-form-item>
        <el-form-item label="描述"><el-input v-model="newTag.description" type="textarea" :rows="3" placeholder="描述（可选）" /></el-form-item>
        <el-form-item label="颜色"><el-color-picker v-model="newTag.color" :predefine="presetColors" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="showTagDialog = false">取消</el-button><el-button type="primary" @click="createTag">创建</el-button></template>
    </el-dialog>

    <!-- Folder dialog -->
    <el-dialog append-to-body v-model="showFolderDialog" class="folder-picker-dialog" title="添加扫描目录" width="720px" align-center>
      <p class="dialog-intro">浏览服务器可访问的目录，选择需要扫描的照片或书籍目录。</p>
      <div class="folder-picker-layout">
        <section class="folder-tree-panel">
          <header><strong>目录树</strong><small>点击箭头展开，点击目录进行选择</small></header>
          <el-tree
            class="folder-browser-tree"
            node-key="path"
            lazy
            highlight-current
            :load="loadFolderTreeNode"
            :props="{ label: 'name', children: 'children', isLeaf: 'isLeaf' }"
            @node-click="selectBrowseFolder"
          >
            <template #default="{ data }">
              <span class="folder-tree-node" :class="{ selected: selectedBrowsePath === data.path }">
                <el-icon><FolderOpened /></el-icon><span>{{ data.name }}</span>
              </span>
            </template>
          </el-tree>
        </section>
        <el-form class="folder-details-form" label-position="top">
          <el-form-item label="已选路径">
            <el-input v-model="newFolder.path" readonly placeholder="请从左侧目录树选择" />
          </el-form-item>
          <el-form-item label="自定义名称">
            <el-input v-model="newFolder.name" placeholder="默认使用所选目录路径" clearable />
          </el-form-item>
          <el-form-item label="目录描述">
            <el-input v-model="newFolder.description" type="textarea" :rows="3" maxlength="500" show-word-limit placeholder="例如：家庭照片、摄影作品或电子书封面目录（可选）" />
          </el-form-item>
        <el-form-item label="存储模式"><el-select v-model="newFolder.storageMode" style="width:100%"><el-option label="复制到本地存储" value="COPY" /><el-option label="仅链接（不复制）" value="LINK" /></el-select></el-form-item>
        </el-form>
      </div>
      <template #footer><el-button @click="showFolderDialog = false">取消</el-button><el-button type="primary" :icon="Plus" :disabled="!newFolder.path" @click="createFolder">添加目录</el-button></template>
    </el-dialog>

    <!-- Edit tag dialog -->
    <el-dialog append-to-body v-model="showEditTagDialog" title="编辑标签" width="420px">
      <el-form label-position="top">
        <el-form-item label="标签名称"><el-input v-model="editTagData.name" placeholder="标签名称" /></el-form-item>
        <el-form-item label="描述"><el-input v-model="editTagData.description" type="textarea" :rows="3" placeholder="描述（可选）" /></el-form-item>
        <el-form-item label="颜色"><el-color-picker v-model="editTagData.color" :predefine="presetColors" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="showEditTagDialog = false">取消</el-button><el-button type="primary" @click="saveEditedTag">保存</el-button></template>
    </el-dialog>
  </div>
</template>

<style scoped>
.content-panel.folder-settings { display: grid; gap: 16px; padding: 20px; }
.folder-settings .panel-header-row { flex-wrap: wrap; justify-content: space-between; gap: 12px; margin: 0; }
.folder-settings-title { margin: 0; color: var(--text-primary); font-size: 17px; font-weight: 650; }
.folder-toolbar { display: flex; flex-wrap: wrap; gap: 8px; }
.folder-toolbar :deep(.el-button + .el-button) { margin-left: 0; }
.folder-settings .folder-card { min-width: 0; margin-bottom: 0; }
.folder-settings .folder-header, .folder-settings .folder-actions { flex-wrap: wrap; gap: 8px; }
.folder-settings .folder-info-grid code { overflow-wrap: anywhere; }
.folder-empty { min-width: 0; padding: 24px 16px; border: 1px dashed var(--separator); border-radius: 14px; background: color-mix(in srgb, var(--bg-secondary) 65%, transparent); }
@media (max-width: 600px) {
  .content-panel.folder-settings { gap: 14px; padding: 16px; }
  .folder-toolbar { width: 100%; }
}

.settings-nav.el-menu{border-right:0;background:var(--bg-card);--el-menu-item-height:42px;--el-menu-hover-bg-color:var(--accent-soft);--el-menu-bg-color:transparent}.settings-nav :deep(.el-menu-item){gap:8px;border-radius:10px}.settings-nav :deep(.el-menu-item.is-active){background:var(--accent-soft)}

.settings-page {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
}

.settings-header {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 16px;
  flex-shrink: 0;
}

.back-btn {
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--accent);
  padding: 4px;
}

.settings-title {
  font-size: 20px;
  font-weight: 600;
}

/* Body - no divider line, use spacing and background */
.settings-body {
  display: flex;
  flex: 1;
  min-height: 0;
  gap: 16px;
}

/* Left nav */
.settings-nav {
  width: 200px;
  flex-shrink: 0;
  padding: 8px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  overflow-y: auto;
}

.nav-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 14px;
  border-radius: var(--radius-md);
  color: var(--text-secondary);
  font-size: 14px;
  font-weight: 500;
  transition: all 0.15s ease;
  text-align: left;
  width: 100%;
}

.nav-item:hover {
  background: var(--bg-tertiary);
  color: var(--text-primary);
}

.nav-item.active {
  background: var(--accent);
  color: #ffffff;
}

.nav-icon { flex-shrink: 0; }
.nav-label { white-space: nowrap; }

/* Right content */
.settings-content {
  flex: 1;
  min-width: 0;
  overflow-y: auto;
  padding: 8px 24px 24px;
}

.content-panel {
  max-width: 800px;
}

.panel-title {
  font-size: 18px;
  font-weight: 600;
  margin-bottom: 16px;
  color: var(--text-primary);
}

.panel-header-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
}

.panel-header-row .panel-title {
  margin-bottom: 0;
}

/* Cards */
.panel-card {
  background: var(--bg-secondary);
  border-radius: var(--radius-md);
  padding: 16px 18px;
  margin-bottom: 12px;
  border: 0.5px solid var(--glass-border);
}

.setting-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.setting-info {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.label-text {
  font-size: 15px;
  font-weight: 500;
  color: var(--text-primary);
}

.label-desc {
  font-size: 13px;
  color: var(--text-secondary);
}

.setting-select {
  padding: 8px 12px;
  border: 1px solid var(--separator);
  border-radius: 8px;
  background: var(--bg-primary);
  color: var(--text-primary);
  font-size: 14px;
  min-width: 160px;
}

/* Theme cards */
.theme-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 12px;
  margin-top: 14px;
}

.theme-card {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 18px 12px;
  border: 2px solid var(--separator);
  border-radius: var(--radius-md);
  background: var(--bg-primary);
  cursor: pointer;
  transition: all 0.2s;
}

.theme-card:hover { border-color: var(--accent); }
.theme-card.active { border-color: var(--accent); background: rgba(10, 132, 255, 0.08); }
.theme-icon-lg { font-size: 28px; }
.theme-name-lg { font-size: 14px; font-weight: 600; color: var(--text-primary); }
.theme-desc { font-size: 11px; color: var(--text-secondary); text-align: center; line-height: 1.4; }
.theme-card.active .theme-name-lg { color: var(--accent); }

/* Dock config */
.dock-config-grid {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin-top: 14px;
}

.dock-config-item {
  display: flex;
  align-items: center;
  gap: 12px;
}

.dock-config-item label {
  width: 100px;
  font-size: 13px;
  color: var(--text-secondary);
  flex-shrink: 0;
}

.config-slider {
  flex: 1;
  height: 4px;
  -webkit-appearance: none;
  appearance: none;
  background: var(--bg-tertiary);
  border-radius: 2px;
  outline: none;
}

.config-slider::-webkit-slider-thumb {
  -webkit-appearance: none;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: var(--accent);
  cursor: pointer;
}

.config-value {
  width: 50px;
  text-align: right;
  font-size: 13px;
  color: var(--text-primary);
  font-weight: 500;
}

/* Sliders */
.slider-row {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 14px;
}

.threshold-slider {
  flex: 1;
  height: 4px;
  -webkit-appearance: none;
  background: var(--bg-tertiary);
  border-radius: 2px;
  outline: none;
}

.threshold-slider::-webkit-slider-thumb {
  -webkit-appearance: none;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: var(--accent);
  cursor: pointer;
}

.threshold-badge {
  font-size: 16px;
  font-weight: 700;
  color: var(--accent);
  min-width: 36px;
  text-align: center;
  background: rgba(10, 132, 255, 0.12);
  padding: 4px 10px;
  border-radius: 8px;
}

/* Buttons */
.btn-primary, .btn-secondary {
  border-radius: 8px;
  padding: 8px 14px;
  cursor: pointer;
  white-space: nowrap;
  font-size: 14px;
  font-weight: 500;
  transition: opacity 0.15s;
}

.btn-primary { color: white; background: var(--accent); }
.btn-secondary { color: var(--text-primary); background: var(--bg-tertiary); border: 1px solid var(--separator); }
.btn-primary:disabled, .btn-secondary:disabled { opacity: .5; cursor: not-allowed; }

/* User table */
.user-table {
  display: flex;
  flex-direction: column;
  gap: 0;
}

.table-header, .table-row {
  display: grid;
  grid-template-columns: 1.2fr 1fr 0.8fr 0.7fr 1.2fr 1.2fr 1.5fr;
  gap: 8px;
  padding: 10px 8px;
  align-items: center;
  font-size: 13px;
}

.table-header {
  font-weight: 600;
  color: var(--text-secondary);
  border-bottom: 1px solid var(--separator);
}

.table-row {
  border-bottom: 0.5px solid var(--separator);
}

.role-badge {
  padding: 2px 8px;
  border-radius: 6px;
  font-size: 12px;
  font-weight: 500;
}

.role-badge.admin { background: rgba(10, 132, 255, 0.15); color: var(--accent); }
.role-badge.user { background: var(--bg-tertiary); color: var(--text-secondary); }

.status-badge {
  padding: 2px 8px;
  border-radius: 6px;
  font-size: 12px;
}

.status-badge.enabled { background: rgba(48, 209, 88, 0.15); color: var(--success); }
.status-badge.disabled { background: rgba(255, 69, 58, 0.15); color: var(--danger); }

.cell-date { font-size: 12px; color: var(--text-secondary); }
.cell-actions { display: flex; gap: 8px; flex-wrap: wrap; }

.action-link {
  font-size: 12px;
  color: var(--accent);
  white-space: nowrap;
  cursor: pointer;
}

.action-link.danger { color: var(--danger); }

/* Folder cards */
.folder-card { margin-bottom: 12px; }

.folder-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
}

.folder-actions { display: flex; gap: 8px; }

.folder-status {
  padding: 2px 8px;
  border-radius: 6px;
  font-size: 11px;
  margin-left: 8px;
}

.folder-status.idle { background: var(--bg-tertiary); color: var(--text-secondary); }
.folder-status.scanning { background: rgba(10, 132, 255, 0.15); color: var(--accent); }
.folder-status.completed { background: rgba(48, 209, 88, 0.15); color: var(--success); }
.folder-status.error { background: rgba(255, 69, 58, 0.15); color: var(--danger); }

.folder-info-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 6px;
  font-size: 13px;
}

.folder-info-grid .info-label {
  color: var(--text-tertiary);
  margin-right: 8px;
}

.folder-info-grid code {
  font-size: 12px;
  color: var(--accent);
  word-break: break-all;
}

.folder-description {
  grid-column: 1 / -1;
  line-height: 1.5;
}

.folder-picker-layout {
  display: grid;
  grid-template-columns: minmax(280px, .9fr) minmax(300px, 1.1fr);
  gap: 20px;
}

.folder-tree-panel {
  min-width: 0;
  overflow: hidden;
  border: 1px solid var(--separator);
  border-radius: 13px;
  background: color-mix(in srgb, var(--bg-tertiary) 72%, transparent);
}

.folder-tree-panel header {
  display: grid;
  gap: 3px;
  padding: 13px 15px;
  border-bottom: 1px solid var(--separator);
}

.folder-tree-panel header strong {
  color: var(--text-primary);
  font-size: 13px;
}

.folder-tree-panel header small {
  color: var(--text-tertiary);
  font-size: 10px;
}

.folder-browser-tree {
  height: 310px;
  overflow: auto;
  padding: 8px;
  background: transparent;
  color: var(--text-primary);
  --el-tree-node-hover-bg-color: var(--accent-soft);
}

.folder-browser-tree :deep(.el-tree-node__content) {
  height: 34px;
  border-radius: 8px;
}

.folder-browser-tree :deep(.el-tree-node.is-current > .el-tree-node__content) {
  background: var(--accent-soft);
  color: var(--accent);
}

.folder-tree-node {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 7px;
}

.folder-tree-node span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.folder-tree-node .el-icon,
.folder-tree-node.selected {
  color: var(--accent);
}

.folder-details-form {
  min-width: 0;
}

.folder-details-form :deep(.el-form-item:last-child) {
  margin-bottom: 0;
}

@media (max-width: 680px) {
  .folder-picker-layout {
    grid-template-columns: 1fr;
  }

  .folder-browser-tree {
    height: 230px;
  }
}

.scan-progress-bar {
  height: 4px;
  background: var(--bg-tertiary);
  border-radius: 2px;
  margin-top: 10px;
  overflow: hidden;
}

.progress-fill {
  height: 100%;
  background: var(--accent);
  border-radius: 2px;
  transition: width 0.3s;
}

.folder-error {
  margin-top: 8px;
  font-size: 12px;
  color: var(--danger);
}

/* Model cards */
.model-root-card {
  display: flex;
  align-items: center;
  gap: 12px;
}

.model-root-path {
  color: var(--accent);
  font-family: var(--font-mono);
  font-size: 14px;
  background: var(--bg-tertiary);
  padding: 4px 10px;
  border-radius: 6px;
}

.model-card-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
}

.model-name-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.model-state { font-size: 12px; color: var(--text-tertiary); }
.model-state.loaded { color: var(--success); }
.model-state.error { color: var(--danger); }

.model-path-input {
  flex: 1;
  padding: 9px 10px;
  border: 1px solid var(--separator);
  border-radius: 8px;
  background: var(--bg-primary);
  color: var(--text-primary);
  font-size: 14px;
}

.model-error {
  margin: 8px 0 0;
  font-size: 12px;
  color: var(--danger);
  word-break: break-word;
}

.model-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

/* Model Tab Bar */

.tab-count-badge {
  display: flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 18px;
  border-radius: 9px;
  background: var(--accent);
  color: white;
  font-size: 10px;
  font-weight: 600;
  padding: 0 4px;
}

/* Model Type Card (Local tab) */
.local-model-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 340px), 1fr));
  grid-auto-rows: 1fr;
  align-items: stretch;
  gap: 10px;
}

.model-catalog-link,
.model-uses {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 10px;
}

.model-catalog-link { margin-top: 6px; }

.model-current-path {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 8px;
  margin: 0;
}

.model-current-path code {
  min-width: 0;
  overflow-wrap: anywhere;
}

.model-type-card.panel-card {
  min-width: 0;
  margin: 0;
  padding: 12px 14px;
}

.model-type-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
}

.model-type-info {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.model-type-info strong {
  font-size: 14px;
  color: var(--text-primary);
}

.model-default-name {
  font-size: 12px;
  color: var(--text-tertiary);
}

.model-type-status {
  font-size: 12px;
  padding: 3px 10px;
  border-radius: 10px;
  font-weight: 500;
  white-space: nowrap;
}

.model-type-status.in-use { background: rgba(48, 209, 88, 0.15); color: var(--success); }
.model-type-status.installed { background: rgba(10, 132, 255, 0.15); color: var(--accent); }
.model-type-status.failed { background: rgba(255, 69, 58, 0.15); color: var(--danger); }
.model-type-status.not-configured { background: var(--bg-tertiary); color: var(--text-tertiary); }
.model-type-status.not-downloaded { background: rgba(255, 159, 10, 0.15); color: #ff9500; }

.model-local-config {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-top: 8px;
}

.model-path-row,
.model-config-footer {
  display: flex;
  align-items: center;
  gap: 8px;
}

.model-config-footer {
  flex-wrap: wrap;
  justify-content: space-between;
}

.model-path-row .model-path-input {
  min-width: 0;
  padding: 0;
  border: 0;
  background: transparent;
}

.model-toggle {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  white-space: nowrap;
  font-size: 12px;
}

.model-meta-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.model-meta-tag {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 6px;
  background: var(--bg-tertiary);
  color: var(--text-secondary);
}

.model-meta-tag.ok { background: rgba(48, 209, 88, 0.15); color: var(--success); }
.model-meta-tag.warn { background: rgba(255, 159, 10, 0.15); color: #ff9500; }
.model-meta-tag.err { background: rgba(255, 69, 58, 0.15); color: var(--danger); }

.model-not-supported-hint {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 8px;
  padding: 6px 8px;
  background: var(--bg-tertiary);
  border-radius: 8px;
}

/* Online Models Grid */
.online-models-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(340px, 1fr));
  gap: 12px;
}

.online-model-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.online-model-top {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
}

.online-model-name-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.online-model-name-row strong {
  font-size: 14px;
  color: var(--text-primary);
}

.online-model-type-tag {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 6px;
  background: rgba(10, 132, 255, 0.12);
  color: var(--accent);
}

.online-model-meta {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 4px 12px;
  font-size: 12px;
}

.online-model-meta > div {
  display: flex;
  gap: 6px;
}

.online-model-meta .info-label {
  flex-shrink: 0;
}

.source-text {
  color: var(--text-secondary);
  word-break: break-all;
}

.online-model-actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 4px;
}

/* Download Progress */
.online-download-progress {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.download-progress-bar {
  height: 6px;
  background: var(--bg-tertiary);
  border-radius: 3px;
  overflow: hidden;
}

.progress-fill {
  height: 100%;
  background: var(--accent);
  border-radius: 3px;
  transition: width 0.3s;
}

.download-progress-meta {
  display: flex;
  justify-content: space-between;
  font-size: 11px;
  color: var(--text-secondary);
}

.download-progress-actions {
  display: flex;
  gap: 8px;
}

/* Download Task Card */
.download-task-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.download-task-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
}

.download-task-header strong {
  font-size: 14px;
  color: var(--text-primary);
}

.download-task-type {
  font-size: 12px;
  color: var(--text-secondary);
  margin-left: 8px;
}

.download-status-badge {
  font-size: 12px;
  padding: 3px 10px;
  border-radius: 10px;
  font-weight: 500;
}

.download-status-badge.downloading { background: rgba(10, 132, 255, 0.15); color: var(--accent); }
.download-status-badge.paused { background: rgba(255, 159, 10, 0.15); color: #ff9500; }
.download-status-badge.completed { background: rgba(48, 209, 88, 0.15); color: var(--success); }
.download-status-badge.installed { background: rgba(48, 209, 88, 0.2); color: var(--success); }
.download-status-badge.failed { background: rgba(255, 69, 58, 0.15); color: var(--danger); }
.download-status-badge.cancelled { background: var(--bg-tertiary); color: var(--text-tertiary); }
.download-status-badge.pending { background: rgba(255, 159, 10, 0.15); color: #ff9500; }

.download-task-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  font-size: 12px;
  color: var(--text-secondary);
}

.download-error-msg {
  font-size: 12px;
  color: var(--danger);
  background: rgba(255, 69, 58, 0.08);
  padding: 6px 10px;
  border-radius: 6px;
}

.download-task-actions {
  display: flex;
  gap: 8px;
}

/* Tag management */
.tag-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 0;
  border-bottom: 0.5px solid var(--separator);
}

.tag-row:last-child { border-bottom: none; }

.tag-color-dot {
  width: 12px;
  height: 12px;
  border-radius: 50%;
  flex-shrink: 0;
}

.tag-name {
  font-size: 14px;
  font-weight: 500;
  flex: 1;
}

.tag-photo-count {
  font-size: 12px;
  color: var(--text-secondary);
}

.tag-desc-text {
  font-size: 12px;
  color: var(--text-tertiary);
  flex: 0 1 auto;
  max-width: 200px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.tag-search-input {
  margin-bottom: 12px;
}

/* Info grid */
.info-grid {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.info-item {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
}

.info-label {
  font-size: 13px;
  color: var(--text-tertiary);
  flex-shrink: 0;
}

.folder-usage-total {
  color: var(--text-tertiary);
  font-size: 12px;
}

.app-folder-usage-list {
  display: grid;
  gap: 10px;
}

.app-folder-usage-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  background: var(--bg-primary);
}

.app-folder-usage-item > div {
  display: grid;
  gap: 4px;
  min-width: 0;
}

.app-folder-usage-item strong {
  color: var(--text-primary);
  font-size: 13px;
}

.app-folder-usage-item code {
  overflow: hidden;
  color: var(--text-tertiary);
  font-size: 11px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.app-folder-usage-item > span {
  flex-shrink: 0;
  color: var(--text-primary);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

/* Dialogs */
.dialog-overlay {
  position: fixed;
  inset: 0;
  z-index: 1000;
  background: rgba(0, 0, 0, 0.55);
  display: grid;
  place-items: center;
  padding: 16px;
}

.dialog-card {
  width: min(420px, 100%);
  background: var(--bg-secondary);
  border-radius: 14px;
  padding: 20px;
  box-shadow: 0 20px 60px rgba(0, 0, 0, 0.4);
}

.dialog-card h3 {
  font-size: 18px;
  margin-bottom: 16px;
}

.dialog-body {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-bottom: 16px;
}

.dialog-input {
  padding: 10px 12px;
  border: 1px solid var(--separator);
  border-radius: 8px;
  background: var(--bg-primary);
  color: var(--text-primary);
  font-size: 14px;
  font-family: inherit;
  outline: none;
}

.dialog-input:focus { border-color: var(--accent); }

.color-label {
  font-size: 13px;
  color: var(--text-secondary);
}

.dialog-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

.empty-text {
  padding: 20px;
  color: var(--text-secondary);
  text-align: center;
  font-size: 14px;
}

/* Tasks & Logs */

.task-page-controls,
.task-page-buttons {
  display: flex;
  align-items: center;
  gap: 8px;
}

.task-page-controls {
  flex-wrap: wrap;
  justify-content: flex-end;
  padding-top: 12px;
  font-size: 14px;
}

@media (max-width: 640px) {
  .task-page-controls { justify-content: flex-start; }
}

.task-page-size {
  width: 116px;
}

.task-table-card {
  min-width: 0;
  overflow: hidden;
  padding: 8px 10px 10px;
}

.ai-index-stage-group {
  min-width: 0;
  margin: 12px 0 0;
  padding: 6px 12px;
  border: 1px solid var(--separator);
  border-radius: 8px;
}

.ai-index-stage-group legend {
  padding-inline: 4px;
}

.ai-index-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 16px;
}

.ai-index-actions .el-button { margin-left: 0; }

.ai-index-status {
  display: grid;
  gap: 8px;
  max-width: 480px;
  margin-top: 16px;
  color: var(--text-secondary);
  font-size: 13px;
}

.task-log-status {
  font-size: 12px;
  padding: 3px 10px;
  border-radius: 10px;
  font-weight: 500;
}

.task-log-status.pending { background: rgba(255, 159, 10, 0.15); color: #ff9500; }
.task-log-status.running { background: rgba(10, 132, 255, 0.15); color: var(--accent); }
.task-log-status.completed { background: rgba(48, 209, 88, 0.15); color: var(--success); }
.task-log-status.failed { background: rgba(255, 69, 58, 0.15); color: var(--danger); }

.index-result { max-height: 72vh; overflow-y: auto; display: grid; gap: 18px; padding: 2px 4px 8px; color: var(--text-primary); }
.index-summary { padding: 16px; border-radius: 12px; background: var(--bg-tertiary); }
.index-summary-heading { display: flex; justify-content: space-between; align-items: center; margin-bottom: 10px; }
.index-summary-heading strong { font-size: 15px; }
.index-summary-heading span { color: var(--text-secondary); font-variant-numeric: tabular-nums; }
.index-counts { display: flex; flex-wrap: wrap; gap: 8px 22px; margin-top: 13px; color: var(--text-secondary); font-size: 13px; }
.index-counts b { color: var(--text-primary); }
.index-meta { margin: 10px 0 0; color: var(--text-secondary); font-size: 13px; overflow-wrap: anywhere; }
.index-result-section h3 { margin: 0; font-size: 15px; }
.task-photo-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(100px, 1fr)); gap: 10px; min-height: 80px; margin: 12px 0; }
.task-photo { padding: 0; border: 1px solid var(--separator); border-radius: 10px; overflow: hidden; background: var(--bg-tertiary); color: var(--text-secondary); cursor: pointer; text-align: left; min-width: 0; }
.task-photo img, .task-photo > span { width: 100%; aspect-ratio: 1; object-fit: cover; display: grid; place-items: center; }
.task-photo small { display: block; padding: 6px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.index-filename { margin: 5px 0 12px; color: var(--text-secondary); font-size: 13px; overflow-wrap: anywhere; }
.index-result-list { margin: 0; border: 1px solid var(--separator); border-radius: 12px; overflow: hidden; }
.index-result-list > div { display: grid; grid-template-columns: 100px minmax(0, 1fr); gap: 12px; padding: 12px 14px; border-bottom: 1px solid var(--separator); }
.index-result-list > div:last-child { border-bottom: 0; }
.index-result-list dt { color: var(--text-secondary); font-size: 13px; font-weight: 600; }
.index-result-list dd { margin: 0; color: var(--text-primary); line-height: 1.65; white-space: pre-wrap; overflow-wrap: anywhere; }
.index-stages { border: 1px solid var(--separator); border-radius: 12px; overflow: hidden; }
.index-stages summary { cursor: pointer; padding: 12px 14px; font-weight: 600; }
.index-stages summary span { margin-left: 8px; color: var(--text-secondary); font-size: 12px; font-weight: 400; }
.index-stage-list { padding: 0 14px 8px; }
.index-stage { display: flex; justify-content: space-between; gap: 12px; padding: 8px 0; border-top: 1px solid var(--separator); font-size: 13px; }
.index-stage span:last-child { color: var(--text-secondary); }
@media (max-width: 520px) {
  .index-result-list > div { grid-template-columns: 1fr; gap: 4px; }
}

.task-log-result {
  font-size: 12px;
  color: var(--text-tertiary);
  background: var(--bg-tertiary);
  padding: 6px 10px;
  border-radius: 6px;
  max-height: 55vh;
  overflow: auto;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

/* Storage Management */
.storage-breakdown {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.storage-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 12px;
  background: var(--bg-tertiary);
  border-radius: 8px;
}

.storage-item.total {
  background: rgba(10, 132, 255, 0.08);
  border: 1px solid rgba(10, 132, 255, 0.2);
}

.storage-label {
  font-size: 13px;
  color: var(--text-secondary);
}

.storage-item.total .storage-label {
  font-weight: 600;
  color: var(--text-primary);
}

.storage-value {
  font-size: 13px;
  font-weight: 500;
  color: var(--text-primary);
}

.disk-usage-bar {
  height: 8px;
  background: var(--bg-tertiary);
  border-radius: 4px;
  overflow: hidden;
  margin-bottom: 8px;
}

.disk-used {
  height: 100%;
  background: var(--accent);
  border-radius: 4px;
  transition: width 0.3s;
}

.disk-usage-meta {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: var(--text-secondary);
}

.storage-path-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.storage-path-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 8px 12px;
  background: var(--bg-tertiary);
  border-radius: 8px;
}

.storage-path-item .info-label {
  width: 80px;
  flex-shrink: 0;
}

.storage-path-item code {
  font-size: 12px;
  color: var(--accent);
  word-break: break-all;
}

/* System Info - Stats Grid */
.stats-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 12px;
}

.stat-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  padding: 14px 8px;
  background: var(--bg-tertiary);
  border-radius: 8px;
}

.stat-value {
  font-size: 24px;
  font-weight: 700;
  color: var(--accent);
}

.stat-label {
  font-size: 12px;
  color: var(--text-secondary);
}

.ai-status-badge {
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 6px;
  font-weight: 500;
}

.ai-status-badge.healthy { background: rgba(48, 209, 88, 0.15); color: var(--success); }
.ai-status-badge.offline { background: rgba(255, 69, 58, 0.15); color: var(--danger); }

/* Responsive */
@media (max-width: 760px) {
  .settings-body { flex-direction: column; gap: 0; }

  .settings-nav {
    width: 100%;
    flex-direction: row;
    overflow-x: auto;
    padding: 8px 12px;
    gap: 4px;
  }

  .nav-item { flex-shrink: 0; padding: 8px 14px; }
  .nav-item .nav-label { font-size: 13px; }

  .settings-content { padding: 16px; }

  .table-header, .table-row {
    grid-template-columns: 1fr 1fr;
    font-size: 12px;
  }

  .table-header span:nth-child(3),
  .table-header span:nth-child(4),
  .table-header span:nth-child(5),
  .table-header span:nth-child(6),
  .table-row span:nth-child(3),
  .table-row span:nth-child(4),
  .table-row span:nth-child(5),
  .table-row span:nth-child(6) {
    display: none;
  }
}

/* ===== Settings workspace refresh ===== */
.settings-page {
  height: 100%;
  min-height: 0;
  padding: 20px clamp(16px, 3vw, 40px) calc(var(--tab-content-padding) + 20px);
  overflow-y: auto;
  background:
    radial-gradient(circle at 16% 4%, color-mix(in srgb, var(--accent) 10%, transparent), transparent 24rem),
    var(--bg-primary);
}

.settings-body {
  width: min(1360px, 100%);
  min-height: min(820px, calc(100vh - 120px));
  margin: 0 auto;
  gap: 24px;
  align-items: flex-start;
}

.settings-sidebar {
  position: sticky;
  top: 0;
  width: 244px;
  max-height: calc(100vh - 92px);
  flex: 0 0 244px;
  padding: 16px;
  overflow-y: auto;
  border: 1px solid var(--glass-border);
  border-radius: 20px;
  background: color-mix(in srgb, var(--bg-secondary) 88%, transparent);
  box-shadow: 0 16px 46px rgba(0, 0, 0, 0.12);
  backdrop-filter: blur(24px) saturate(150%);
  -webkit-backdrop-filter: blur(24px) saturate(150%);
}

.settings-brand {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 54px;
  padding: 2px 2px 16px;
  margin-bottom: 8px;
  border-bottom: 1px solid var(--separator);
}

.back-btn {
  width: 38px;
  height: 38px;
  flex: 0 0 38px;
  padding: 0;
  border: 1px solid var(--glass-border);
  border-radius: 12px;
  background: var(--bg-tertiary);
  color: var(--text-primary);
  transition: transform .18s ease, background .18s ease, color .18s ease;
}

.back-btn:hover {
  color: var(--accent);
  transform: translateX(-2px);
}

.settings-eyebrow {
  display: block;
  margin-bottom: 3px;
  color: var(--accent);
  font-size: 10px;
  font-weight: 750;
  letter-spacing: .13em;
}

.settings-title {
  font-size: 19px;
  line-height: 1.15;
  letter-spacing: -.02em;
}

.settings-nav {
  width: 100%;
  padding: 0;
  gap: 0;
  overflow: visible;
}

.settings-nav-group-title {
  padding: 3px 9px 4px;
  color: var(--text-tertiary);
  font-size: 10px;
  font-weight: 700;
  letter-spacing: .08em;
  line-height: 1.4;
}

.nav-item {
  min-height: 42px;
  gap: 10px;
  padding: 6px 8px;
  border: 1px solid transparent;
  border-radius: 12px;
  font-size: 13px;
}

.nav-icon-wrap {
  display: grid;
  width: 32px;
  height: 32px;
  flex: 0 0 32px;
  place-items: center;
  border-radius: 9px;
  background: var(--bg-tertiary);
  color: var(--text-secondary);
  transition: inherit;
}

.nav-chevron {
  margin-left: auto;
  opacity: 0;
  transform: translateX(-4px);
  transition: opacity .18s ease, transform .18s ease;
}

.nav-item:hover {
  border-color: var(--glass-border);
  background: color-mix(in srgb, var(--bg-tertiary) 70%, transparent);
}

.nav-item.active {
  border-color: color-mix(in srgb, var(--accent) 28%, transparent);
  background: color-mix(in srgb, var(--accent) 12%, var(--bg-secondary));
  color: var(--accent);
  box-shadow: none;
}

.nav-item.active .nav-icon-wrap {
  background: var(--accent);
  color: #fff;
  box-shadow: 0 6px 18px color-mix(in srgb, var(--accent) 28%, transparent);
}

.nav-item.active .nav-chevron {
  opacity: .8;
  transform: translateX(0);
}

.settings-content {
  flex: 1;
  min-width: 0;
  padding: 0;
  overflow: visible;
}

.content-panel {
  max-width: none;
  animation: settings-panel-in .22s ease-out;
}

@keyframes settings-panel-in {
  from { opacity: 0; transform: translateY(5px); }
  to { opacity: 1; transform: translateY(0); }
}

.panel-header-row {
  min-height: 38px;
  justify-content: flex-end;
  margin: -2px 0 12px;
}

.panel-title {
  font-size: 17px;
}

.panel-card {
  padding: 20px 22px;
  margin-bottom: 14px;
  border: 1px solid var(--glass-border);
  border-radius: 16px;
  background: color-mix(in srgb, var(--bg-secondary) 94%, transparent);
  box-shadow: 0 8px 28px rgba(0, 0, 0, .07);
}

.label-text {
  font-size: 14px;
  font-weight: 650;
}

.label-desc {
  max-width: 620px;
  margin-top: 2px;
  line-height: 1.5;
}

.btn-primary,
.btn-secondary {
  min-height: 38px;
  padding: 8px 15px;
  border-radius: 10px;
  font-weight: 650;
  transition: transform .16s ease, filter .16s ease, opacity .16s ease;
}

.btn-primary:hover:not(:disabled),
.btn-secondary:hover:not(:disabled) {
  transform: translateY(-1px);
  filter: brightness(1.07);
}

.btn-primary:active:not(:disabled),
.btn-secondary:active:not(:disabled) {
  transform: translateY(0);
}

.theme-grid {
  gap: 10px;
}

.theme-card {
  position: relative;
  min-height: 132px;
  padding: 18px 14px;
  border: 1px solid var(--separator);
  border-radius: 14px;
  background: var(--bg-primary);
}

.theme-card::after {
  content: '';
  position: absolute;
  top: 10px;
  right: 10px;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--separator);
}

.theme-card.active {
  border-color: var(--accent);
  background: color-mix(in srgb, var(--accent) 9%, var(--bg-primary));
  box-shadow: inset 0 0 0 1px var(--accent);
}

.theme-card.active::after {
  background: var(--accent);
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--accent) 15%, transparent);
}

.dock-config-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px 22px;
}

.dock-config-item {
  display: grid;
  grid-template-columns: 88px minmax(80px, 1fr) 50px;
  min-height: 38px;
}

.dock-config-item label {
  width: auto;
}

.config-slider,
.threshold-slider {
  accent-color: var(--accent);
}

.config-slider::-webkit-slider-thumb,
.threshold-slider::-webkit-slider-thumb {
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--accent) 14%, transparent);
}

.setting-select,
.dialog-input,
.model-path-input {
  min-height: 40px;
  border-color: var(--separator);
  border-radius: 10px;
  background: var(--bg-primary);
  outline: none;
  transition: border-color .16s ease, box-shadow .16s ease;
}

.setting-select:focus,
.dialog-input:focus,
.model-path-input:focus {
  border-color: var(--accent);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--accent) 13%, transparent);
}

.user-table {
  display: block;
  width: 100%;
}

.content-panel > .panel-card:has(.user-table) {
  overflow: hidden;
}

.table-header,
.table-row {
  grid-template-columns: 1.05fr 1fr .8fr .7fr 1.15fr 1.15fr 1.55fr;
  min-height: 48px;
  padding: 10px 6px;
}

.table-row:hover {
  background: color-mix(in srgb, var(--bg-tertiary) 45%, transparent);
}

.cell-username {
  font-weight: 650;
}

.action-link {
  min-height: 28px;
  padding: 4px 7px;
  border-radius: 7px;
  font-weight: 600;
  transition: background .15s ease;
}

.action-link:hover {
  background: color-mix(in srgb, var(--accent) 11%, transparent);
}

.action-link.danger:hover {
  background: color-mix(in srgb, var(--danger) 11%, transparent);
}

.folder-header,
.model-type-header,
.download-task-header {
  gap: 14px;
}

.folder-actions,
.download-task-actions,
.download-progress-actions {
  flex-wrap: wrap;
  justify-content: flex-end;
}

.folder-info-grid {
  grid-template-columns: minmax(260px, 2fr) repeat(2, minmax(100px, .6fr));
  gap: 10px 20px;
  padding-top: 12px;
  border-top: 1px solid var(--separator);
}

.folder-info-grid > div:first-child {
  grid-row: span 2;
}

.model-root-info {
  display: flex;
  width: 100%;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.model-root-path {
  max-width: 75%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.online-models-grid {
  grid-template-columns: repeat(auto-fit, minmax(min(320px, 100%), 1fr));
  gap: 14px;
}

.online-model-card {
  min-height: 220px;
}

.online-model-actions {
  margin-top: auto;
}

.tag-row {
  display: grid;
  grid-template-columns: 14px minmax(100px, 1fr) minmax(100px, 1.4fr) auto auto auto auto;
  gap: 10px;
  min-height: 54px;
}

.tag-name {
  min-width: 0;
}

.info-item {
  min-height: 34px;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--separator);
}

.info-item:last-child {
  padding-bottom: 0;
  border-bottom: 0;
}

.storage-breakdown {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 10px;
}

.storage-item {
  min-height: 78px;
  flex-direction: column;
  align-items: flex-start;
  justify-content: center;
  gap: 5px;
}

.storage-value {
  font-size: 18px;
  font-weight: 700;
}

.disk-usage-bar,
.download-progress-bar {
  height: 8px;
}

.dialog-overlay {
  padding: 20px;
  backdrop-filter: blur(8px);
  -webkit-backdrop-filter: blur(8px);
}

.dialog-card {
  width: min(460px, 100%);
  padding: 24px;
  border: 1px solid var(--glass-border);
  border-radius: 18px;
  box-shadow: 0 24px 80px rgba(0, 0, 0, .42);
}

.dialog-card h3 {
  font-size: 20px;
}

.empty-text {
  min-height: 120px;
  display: grid;
  place-items: center;
  border: 1px dashed var(--separator);
  border-radius: 14px;
  background: color-mix(in srgb, var(--bg-secondary) 65%, transparent);
}

@media (max-width: 1100px) {
  .settings-page {
    padding-inline: 16px;
  }

  .settings-body {
    gap: 16px;
  }

  .settings-sidebar {
    width: 210px;
    flex-basis: 210px;
    padding: 13px;
  }

  .settings-eyebrow {
    display: none;
  }

  .dock-config-grid,
  .storage-breakdown {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .tag-row {
    grid-template-columns: 14px minmax(100px, 1fr) auto auto auto;
  }

  .tag-desc-text {
    display: none;
  }
}

@media (max-width: 760px) {
  .settings-page {
    height: 100%;
    padding: 10px 0 calc(var(--tab-content-padding) + 8px);
  }

  .settings-body {
    flex-direction: column;
    min-height: 0;
    gap: 12px;
  }

  .settings-sidebar {
    position: static;
    width: 100%;
    flex: none;
    padding: 0;
    border: 0;
    border-radius: 0;
    background: transparent;
    box-shadow: none;
    backdrop-filter: none;
    overflow: visible;
  }

  .settings-brand {
    display: none;
  }

  .settings-nav {
    width: 100%;
    flex-direction: row;
    gap: 8px;
    padding: 4px 16px 8px;
    overflow-x: auto;
    scroll-snap-type: x proximity;
    scrollbar-width: none;
  }

  .settings-nav-group-title {
    display: none;
  }

  .nav-item {
    width: auto;
    min-height: 40px;
    flex: 0 0 auto;
    padding: 5px 11px 5px 6px;
    scroll-snap-align: start;
    border-color: var(--glass-border);
    background: var(--bg-secondary);
  }

  .nav-icon-wrap {
    width: 29px;
    height: 29px;
    flex-basis: 29px;
  }

  .nav-chevron {
    display: none;
  }

  .settings-content {
    width: 100%;
    padding: 0 16px;
  }

  .panel-card {
    padding: 17px;
    border-radius: 14px;
  }

  .panel-header-row {
    min-height: 0;
  }

  .setting-row,
  .folder-header,
  .model-type-header,
  .download-task-header {
    align-items: flex-start;
  }

  .theme-grid {
    grid-template-columns: 1fr;
  }

  .theme-card {
    min-height: 82px;
    display: grid;
    grid-template-columns: 42px 1fr;
    grid-template-rows: auto auto;
    justify-items: start;
    text-align: left;
  }

  .theme-icon-lg {
    grid-row: 1 / span 2;
    align-self: center;
  }

  .theme-desc {
    text-align: left;
  }

  .dock-config-grid,
  .storage-breakdown {
    grid-template-columns: 1fr;
  }

  .dock-config-item {
    grid-template-columns: 76px minmax(70px, 1fr) 46px;
    gap: 8px;
  }

  .setting-row {
    flex-wrap: wrap;
  }

  .setting-select {
    width: 100%;
  }

  .content-panel > .panel-card:has(.user-table) {
    padding: 10px;
    margin-inline: -2px;
  }

  .table-header,
  .table-row {
    grid-template-columns: 1.05fr 1fr .8fr .7fr 1.15fr 1.15fr 1.55fr;
  }

  .table-header span:nth-child(n),
  .table-row span:nth-child(n) {
    display: initial;
  }

  .cell-actions {
    display: flex !important;
  }

  .folder-header {
    flex-direction: column;
  }

  .folder-actions {
    justify-content: flex-start;
  }

  .folder-info-grid {
    grid-template-columns: 1fr 1fr;
  }

  .folder-info-grid > div:first-child {
    grid-column: 1 / -1;
    grid-row: auto;
  }

  .model-root-info {
    align-items: flex-start;
    flex-direction: column;
  }

  .model-root-path {
    width: 100%;
    max-width: 100%;
  }

  .online-model-meta {
    grid-template-columns: 1fr;
  }

  .tag-row {
    grid-template-columns: 14px minmax(80px, 1fr) auto auto auto;
  }

  .stats-grid {
    grid-template-columns: repeat(2, 1fr);
  }

  .disk-usage-meta {
    flex-direction: column;
    gap: 4px;
  }

  .storage-path-item,
  .info-item {
    align-items: flex-start;
    flex-direction: column;
    gap: 4px;
  }

  .dialog-card {
    padding: 20px;
  }
}

@media (max-width: 420px) {
  .settings-content,
  .settings-nav {
    padding-inline: 12px;
  }

  .tag-row {
    grid-template-columns: 14px minmax(80px, 1fr) auto auto;
  }

  .tag-photo-count {
    display: none;
  }
}

/* aibook 设置页同构外壳 */
.settings-view {
  width: min(1200px, calc(100% - 32px));
  margin: 0 auto;
  padding: var(--spacing-lg) 0 calc(var(--tab-content-padding) + var(--spacing-xl));
}

.page-header {
  margin-bottom: var(--spacing-xl);
}

.page-title {
  margin: 0 0 var(--spacing-sm);
  color: var(--text-on-page-bg);
  font-size: var(--font-size-4xl);
  font-weight: 700;
  text-shadow: var(--text-on-page-bg-shadow);
}

.page-subtitle {
  margin: 0;
  color: var(--text-on-page-bg-secondary);
  font-size: var(--font-size-base);
}

.settings-layout {
  display: grid;
  grid-template-columns: 200px minmax(0, 1fr);
  align-items: start;
  gap: var(--spacing-xl);
}

.settings-nav {
  position: sticky;
  top: var(--spacing-lg);
  display: block;
  width: auto;
  max-height: calc(100vh - 2 * var(--spacing-lg));
  padding: var(--spacing-sm);
  overflow-y: auto;
  border: var(--glass-border);
  border-radius: var(--radius-lg);
  background: var(--surface-card);
  backdrop-filter: blur(var(--glass-blur, 20px));
  -webkit-backdrop-filter: blur(var(--glass-blur, 20px));
}

.settings-nav-icon {
  width: 20px;
  flex: 0 0 20px;
  text-align: center;
}

.settings-content {
  min-width: 0;
  padding: 0;
  overflow: visible;
}

.content-panel {
  max-width: none;
  animation: settings-panel-in .22s ease-out;
}

.panel-card {
  border: var(--glass-border);
  border-radius: var(--radius-lg);
  background: var(--surface-card);
  box-shadow: none;
  backdrop-filter: blur(var(--glass-blur, 20px));
  -webkit-backdrop-filter: blur(var(--glass-blur, 20px));
}

/* User management */
.user-management {
  display: grid;
  gap: 16px;
}

.user-management-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
}

.user-management-title {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 14px;
}

.section-icon {
  display: grid;
  width: 44px;
  height: 44px;
  flex: 0 0 44px;
  place-items: center;
  border: 1px solid var(--accent-border, var(--separator));
  border-radius: 13px;
  background: var(--accent-soft, var(--primary-alpha-10));
  color: var(--accent);
  font-size: 21px;
  box-shadow: inset 0 1px 0 color-mix(in srgb, white 55%, transparent);
}

.user-management-title h2 {
  margin: 0;
  color: var(--text-primary);
  font-size: 20px;
  line-height: 1.25;
}

.user-management-title p {
  margin: 5px 0 0;
  color: var(--text-secondary);
  font-size: 13px;
  line-height: 1.45;
}

.add-user-button {
  min-height: 40px;
  padding-inline: 17px;
  border: 0;
  border-radius: 11px;
  background: var(--primary-gradient);
  box-shadow: 0 8px 20px color-mix(in srgb, var(--accent) 24%, transparent);
  font-weight: 700;
}

.user-summary {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.user-summary > div {
  display: flex;
  min-height: 64px;
  align-items: center;
  gap: 10px;
  padding: 12px 16px;
  border: 1px solid var(--glass-border);
  border-radius: 14px;
  background: color-mix(in srgb, var(--surface-card) 90%, transparent);
  color: var(--text-secondary);
  backdrop-filter: blur(var(--glass-blur, 18px));
}

.user-summary strong {
  color: var(--text-primary);
  font-size: 22px;
  font-variant-numeric: tabular-nums;
}

.user-summary span {
  font-size: 12px;
  font-weight: 600;
}

.user-table-card {
  overflow: hidden;
  padding: 8px 10px 10px;
}

.user-table {
  min-width: 0;
  --el-table-header-bg-color: transparent;
  --el-table-row-hover-bg-color: color-mix(in srgb, var(--accent) 7%, transparent);
}

.user-table :deep(th.el-table__cell) {
  height: 48px;
  border-bottom-color: var(--separator);
  background: transparent;
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 700;
}

.user-table :deep(td.el-table__cell) {
  height: 70px;
  border-bottom-color: color-mix(in srgb, var(--separator) 74%, transparent);
}

.user-table :deep(.el-table__row:last-child td) {
  border-bottom: 0;
}

.user-identity {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 11px;
}

.user-initial {
  display: grid;
  width: 38px;
  height: 38px;
  flex: 0 0 38px;
  place-items: center;
  border: 1px solid color-mix(in srgb, var(--text-secondary) 18%, transparent);
  border-radius: 50%;
  background: color-mix(in srgb, var(--text-secondary) 10%, var(--bg-tertiary));
  color: var(--text-primary);
  font-size: 14px;
  font-weight: 750;
}

.user-initial.admin {
  border-color: color-mix(in srgb, var(--accent) 24%, transparent);
  background: var(--accent-soft, var(--primary-alpha-10));
  color: var(--accent);
}

.user-identity div {
  display: grid;
  min-width: 0;
  gap: 3px;
}

.user-identity strong,
.user-identity small {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.user-identity strong {
  color: var(--text-primary);
  font-size: 14px;
  font-weight: 700;
}

.user-identity small {
  color: var(--text-tertiary);
  font-size: 11px;
}

.user-badge {
  display: inline-flex;
  min-height: 26px;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 4px 9px;
  border: 1px solid var(--separator);
  border-radius: 999px;
  background: color-mix(in srgb, var(--bg-tertiary) 72%, transparent);
  color: var(--text-secondary);
  font-size: 11px;
  font-weight: 700;
  white-space: nowrap;
}

.user-badge.role.admin {
  border-color: color-mix(in srgb, var(--accent) 25%, transparent);
  background: var(--accent-soft, var(--primary-alpha-10));
  color: var(--accent);
}

.user-badge.status i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
}

.user-badge.enabled {
  border-color: color-mix(in srgb, var(--success) 27%, transparent);
  background: color-mix(in srgb, var(--success) 11%, transparent);
  color: var(--success);
}

.user-badge.disabled {
  border-color: color-mix(in srgb, var(--danger) 25%, transparent);
  background: color-mix(in srgb, var(--danger) 10%, transparent);
  color: var(--danger);
}

.user-management .cell-date {
  color: var(--text-secondary);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.user-actions {
  display: flex;
  justify-content: flex-end;
  gap: 7px;
}

.user-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}

.user-action-button {
  min-height: 32px;
  padding: 6px 9px;
  border-color: color-mix(in srgb, var(--accent) 28%, var(--separator));
  border-radius: 9px;
  background: color-mix(in srgb, var(--accent) 8%, var(--surface-card));
  color: var(--accent);
  font-size: 11px;
  font-weight: 700;
}

.user-action-button.warning {
  border-color: color-mix(in srgb, var(--warning) 28%, var(--separator));
  background: color-mix(in srgb, var(--warning) 9%, var(--surface-card));
  color: var(--warning);
}

.user-action-button.success {
  border-color: color-mix(in srgb, var(--success) 28%, var(--separator));
  background: color-mix(in srgb, var(--success) 9%, var(--surface-card));
  color: var(--success);
}

.user-action-button.danger {
  border-color: color-mix(in srgb, var(--danger) 28%, var(--separator));
  background: color-mix(in srgb, var(--danger) 8%, var(--surface-card));
  color: var(--danger);
}

.user-action-button:hover,
.user-action-button:focus-visible {
  border-color: currentColor;
  background: color-mix(in srgb, currentColor 13%, var(--surface-card));
}

.dialog-intro {
  margin: -4px 0 20px;
  color: var(--text-secondary);
  font-size: 13px;
  line-height: 1.5;
}

:global(.user-create-dialog) {
  border: 1px solid var(--glass-border);
  border-radius: 18px;
  background: var(--surface-elevated);
  box-shadow: var(--shadow-lg);
}

@media (max-width: 900px) {
  .settings-view {
    width: min(100% - 24px, 1200px);
  }

  .settings-layout {
    display: block;
  }

  .settings-nav {
    position: static;
    display: flex;
    width: 100%;
    max-height: none;
    gap: var(--spacing-sm);
    margin-bottom: var(--spacing-xl);
    overflow-x: auto;
    overflow-y: hidden;
    scrollbar-width: thin;
  }

  .user-management-header {
    align-items: flex-start;
  }
}

@media (max-width: 640px) {
  .settings-view {
    width: 100%;
    padding-top: 12px;
  }

  .page-header {
    padding: 0 16px;
  }

  .page-title {
    font-size: 28px;
  }

  .settings-nav {
    border-right: 0;
    border-left: 0;
    border-radius: 0;
  }

  .settings-content {
    padding: 0 12px;
  }

  .user-management-header {
    align-items: stretch;
    flex-direction: column;
  }

  .add-user-button {
    width: 100%;
  }

  .user-summary {
    grid-template-columns: 1fr;
  }

  .user-summary > div {
    min-height: 52px;
  }
}
</style>
