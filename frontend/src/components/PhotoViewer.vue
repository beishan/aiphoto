<script setup lang="ts">
import { hideImages } from '@/composables/imageVisibility'
import { ref, computed, watch, onMounted, onUnmounted } from 'vue'
import { useResizeObserver } from '@vueuse/core'
import { clampPhotoOffset, photoWheelScale, zoomPhotoOffset } from '@/utils/photoTransform'
import type { Photo, PhotoDetail, Album } from '@/types'
import { usePhotoStore } from '@/stores/photoStore'
import { photoApi, type CaptionSample, type CaptionSampleInput } from '@/api/photoApi'
import { taskApi } from '@/api/taskApi'
import { albumApi } from '@/api/albumApi'
import { settingApi, type ModelStatus } from '@/api/settingApi'
import { ElMessage, ElMessageBox, useZIndex } from 'element-plus'

const props = defineProps<{
  show: boolean
  photos: Photo[]
  initialIndex: number
  mediaVisibility?: 'show' | 'hide'
}>()

const emit = defineEmits<{
  'update:show': [value: boolean]
}>()

const { nextZIndex } = useZIndex()
const viewerZIndex = ref(0)
const photoStore = usePhotoStore()
const currentIndex = ref(props.initialIndex)
const showInfo = ref(false)

// Album picker
const showAlbumPicker = ref(false)
const albums = ref<Album[]>([])
const loadingAlbums = ref(false)
const addingToAlbum = ref(false)
const creatingAlbum = ref(false)
const newAlbumName = ref('')
const showCreateAlbum = ref(false)

const hideViewerMedia = computed(() => props.mediaVisibility ? props.mediaVisibility === 'hide' : hideImages.value)
const currentPhoto = computed(() => props.photos[currentIndex.value])
const previewCaption = ref<string | null>(null)
const previewBaseCaption = ref<string | null>(null)
const previewDetailedCaption = ref<string | null>(null)
const previewCommunityCaption = ref<string | null>(null)
const previewGemmaCaption = ref<string | null>(null)
const showAiPicker = ref(false)
const selectedAiStages = ref<string[]>([])
const showAiChat = ref(false)
type ChatModel = 'qwen_caption' | 'qwen_abliterated' | 'gemma_caption'
type ChatMessage = { role: 'user' | 'assistant'; content: string }
const chatModel = ref<ChatModel>('qwen_caption')
const chatModels = ref<ModelStatus[]>([])
const chatModelsLoading = ref(false)
const chatModelLabels: Record<ChatModel, string> = {
  qwen_caption: 'Qwen 原版', qwen_abliterated: 'Qwen 社区版', gemma_caption: 'Gemma 3 社区版',
}
const chatSessions = ref<Partial<Record<ChatModel, ChatMessage[]>>>({})
const chatMessages = computed<ChatMessage[]>({
  get: () => chatSessions.value[chatModel.value] || [],
  set: value => { chatSessions.value[chatModel.value] = value },
})
const chatInput = ref('')
const chatBusy = ref(false)
const chatSaving = ref(false)
const chatPhotoId = ref<number | null>(null)
watch([() => props.show, () => currentPhoto.value?.id], ([visible, id]) => {
  if (showAiChat.value && (!visible || id !== chatPhotoId.value)) {
    showAiChat.value = false
    chatPhotoId.value = null
    chatSessions.value = {}
  }
})
const sampleDialog = ref(false)
const samplePhotoId = ref<number | null>(null)
const samples = ref<CaptionSample[]>([])
const sampleId = ref<number | null>(null)
const sampleSaving = ref(false)
const sampleLoading = ref(false)
const sampleForm = ref<CaptionSampleInput>({ instruction: '', originalAnswer: '', correctedAnswer: '', modelName: 'Qwen2.5-VL', status: 'DRAFT' })

async function openSampleEditor(answer: string, instruction = '', modelName = 'Qwen2.5-VL') {
  const id = currentPhoto.value?.id
  if (!id) return
  samplePhotoId.value = id
  sampleId.value = null
  sampleForm.value = { instruction, originalAnswer: answer, correctedAnswer: answer, modelName, status: 'DRAFT' }
  sampleDialog.value = true
  sampleLoading.value = true
  samples.value = []
  try {
    const { data } = await photoApi.captionSamples(id)
    if (samplePhotoId.value === id && sampleDialog.value) samples.value = data
  } catch {
    ElMessage.error('加载训练样本失败')
  } finally { sampleLoading.value = false }
}

function editSample(sample: CaptionSample) {
  sampleId.value = sample.id
  sampleForm.value = {
    instruction: sample.instruction, originalAnswer: sample.originalAnswer,
    correctedAnswer: sample.correctedAnswer, modelName: sample.modelName, status: sample.status,
  }
}

async function saveSample() {
  const id = samplePhotoId.value
  if (!id || !sampleForm.value.instruction.trim() || !sampleForm.value.correctedAnswer.trim()) {
    ElMessage.warning('请填写指令和最终描述')
    return
  }
  sampleSaving.value = true
  try {
    await photoApi.saveCaptionSample(id, sampleId.value, sampleForm.value)
    samples.value = (await photoApi.captionSamples(id)).data
    ElMessage.success('训练样本已保存')
    sampleId.value = null
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || '保存训练样本失败')
  } finally { sampleSaving.value = false }
}

async function deleteSample(sample: CaptionSample) {
  const id = samplePhotoId.value
  if (!id) return
  try { await ElMessageBox.confirm('删除该训练样本？', '删除样本', { type: 'warning' }) } catch { return }
  try {
    await photoApi.deleteCaptionSample(id, sample.id)
    samples.value = samples.value.filter(item => item.id !== sample.id)
    if (sampleId.value === sample.id) sampleId.value = null
    ElMessage.success('样本已删除')
  } catch { ElMessage.error('删除训练样本失败') }
}

async function openAiChat() {
  const id = currentPhoto.value?.id
  if (!id) return
  if (chatPhotoId.value !== id) {
    chatPhotoId.value = id
    chatSessions.value = {}
    chatInput.value = ''
  }
  showAiChat.value = true
  chatModelsLoading.value = true
  try {
    const { data } = await settingApi.getModels()
    if (!showAiChat.value || chatPhotoId.value !== id) return
    chatModels.value = data.models.filter(model => Object.prototype.hasOwnProperty.call(chatModelLabels, model.name) && model.enabled)
    if (!chatModels.value.some(model => model.name === chatModel.value) && chatModels.value.length) {
      chatModel.value = chatModels.value[0].name as ChatModel
    }
    initializeChatSession()
  } catch {
    chatModels.value = []
    ElMessage.error('读取模型状态失败，请检查 AI 服务')
  } finally { chatModelsLoading.value = false }
}

function initializeChatSession() {
  if (chatSessions.value[chatModel.value]) return
  const captions: Record<ChatModel, string | null> = {
    qwen_caption: previewDetailedCaption.value,
    qwen_abliterated: previewCommunityCaption.value,
    gemma_caption: gemmaDisplayCaption(previewGemmaCaption.value),
  }
  const caption = captions[chatModel.value]
  chatMessages.value = caption ? [{ role: 'assistant', content: caption }] : []
}

function gemmaDisplayCaption(raw: string | null): string | null {
  if (!raw) return null
  try {
    const value = JSON.parse(raw.replace(/^```(?:json)?\s*/i, '').replace(/\s*```$/, ''))
    return typeof value.description === 'string' ? value.description : raw
  } catch { return raw }
}

async function sendAiChat() {
  const id = chatPhotoId.value
  const content = chatInput.value.trim()
  if (!id || !content || chatBusy.value) return
  const model = chatModel.value
  const existing = [...chatMessages.value]
  const history = [...chatMessages.value.slice(-4).map(item => ({ ...item, content: item.content.slice(0, 1000) })), { role: 'user' as const, content }]
  chatMessages.value = [...existing, { role: 'user', content }]
  chatInput.value = ''
  chatBusy.value = true
  try {
    const { data } = await photoApi.chat(id, history, model)
    if (chatPhotoId.value === id) chatSessions.value[model] = [...existing, { role: 'user', content }, { role: 'assistant', content: data.reply }]
  } catch (error: any) {
    if (chatPhotoId.value === id) {
      chatSessions.value[model] = existing
      chatInput.value = content
      ElMessage.error(error.response?.data?.message || '模型回复失败，请查看 AI 服务状态')
    }
  } finally { chatBusy.value = false }
}

async function saveChatCaption(content: string) {
  const id = chatPhotoId.value
  if (!id || chatSaving.value) return
  const model = chatModel.value
  chatSaving.value = true
  try {
    await photoApi.saveDetailedCaption(id, content, model)
    if (currentPhoto.value?.id === id) {
      if (model === 'qwen_caption') previewDetailedCaption.value = content
      else if (model === 'qwen_abliterated') previewCommunityCaption.value = content
      else previewGemmaCaption.value = content
      indexRefresh.value++
    }
    ElMessage.success('已保存为照片详细描述')
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || '保存详细描述失败')
  } finally { chatSaving.value = false }
}
const aiStageOptions = [
  { value: 'clip', label: '语义向量' },
  { value: 'clip_large', label: '增强语义向量' },
  { value: 'insightface', label: '人脸与人物' },
  { value: 'yolo', label: '物体与分类' },
  { value: 'ocr', label: 'OCR 文字' },
  { value: 'blip_base', label: '基础描述' },
  { value: 'blip', label: '高级描述' },
  { value: 'qwen_caption', label: 'Qwen 原版详细描述' },
  { value: 'qwen_abliterated', label: '社区版详细描述' },
  { value: 'gemma_caption', label: 'Gemma 详细描述' },
]
const completedAiIndexes = ref(0)
const indexTasks = ref<Record<number, number>>({})
const indexRefresh = ref(0)
const photoDetails = ref<PhotoDetail | null>(null)
const detailStatus = ref<'loading' | 'ready' | 'failed'>('loading')

watch([showInfo, () => props.show, () => currentPhoto.value?.id], async ([open, visible, id], _old, onCleanup) => {
  let active = true
  onCleanup(() => { active = false })
  photoDetails.value = null
  detailStatus.value = 'loading'
  if (!open || !visible || !id) return
  try {
    const { data } = await photoApi.getDetail(id)
    if (!active) return
    photoDetails.value = data
    detailStatus.value = 'ready'
  } catch {
    if (active) detailStatus.value = 'failed'
  }
})
watch([() => props.show, () => currentPhoto.value?.id, indexRefresh], async ([show, id], _previous, onCleanup) => {
  let active = true
  onCleanup(() => { active = false })
  previewCaption.value = show ? (currentPhoto.value?.aiCaptionZh || currentPhoto.value?.aiCaption) ?? null : null
  previewBaseCaption.value = show ? (currentPhoto.value?.baseCaptionZh || currentPhoto.value?.baseCaption) ?? null : null
  previewDetailedCaption.value = show ? currentPhoto.value?.detailedCaption ?? null : null
  previewCommunityCaption.value = show ? currentPhoto.value?.detailedCaptionAbliterated ?? null : null
  previewGemmaCaption.value = show ? currentPhoto.value?.detailedCaptionGemma ?? null : null
  completedAiIndexes.value = 0
  if (!show || !id) return
  try {
    const { data } = await photoApi.get(id)
    if (active) {
      previewCaption.value = data.aiCaptionZh || data.aiCaption
      previewBaseCaption.value = data.baseCaptionZh || data.baseCaption || null
      previewDetailedCaption.value = data.detailedCaption ?? null
      previewCommunityCaption.value = data.detailedCaptionAbliterated ?? null
      previewGemmaCaption.value = data.detailedCaptionGemma ?? null
      completedAiIndexes.value = data.completedAiIndexes ?? 0
    }
  } catch { /* Keep the caption already present in the photo list. */ }
}, { immediate: true })
watch([() => props.show, () => currentPhoto.value?.id, () => indexTasks.value[currentPhoto.value?.id ?? 0]],
  ([show, id, taskId], _previous, onCleanup) => {
    if (!show || !id || !taskId) return
    let active = true
    let timer: ReturnType<typeof setTimeout>
    onCleanup(() => { active = false; clearTimeout(timer) })
    async function poll() {
      try {
        const { data } = await taskApi.get(taskId)
        if (!active) return
        if (['COMPLETED', 'FAILED', 'STOPPED'].includes(data.status)) {
          delete indexTasks.value[id]
          indexRefresh.value++
          return
        }
      } catch { /* Retry while the photo is open. */ }
      if (active) timer = setTimeout(poll, 2000)
    }
    timer = setTimeout(poll, 2000)
  })
const indexingPhoto = ref(false)
async function indexCurrentPhoto() {
  const id = currentPhoto.value?.id
  if (!id || indexingPhoto.value || !selectedAiStages.value.length) return
  indexingPhoto.value = true
  try {
    const { data } = await photoApi.indexStages(id, selectedAiStages.value)
    showAiPicker.value = false
    indexTasks.value[id] = data.taskId
    ElMessage.success(`已提交 AI 索引任务 #${data.taskId}，可在设置的任务与日志中查看`)
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.message || '提交 AI 索引失败')
  } finally { indexingPhoto.value = false }
}

const isVideo = computed(() => {
  return currentPhoto.value?.mediaType === 'VIDEO'
})

const imageArea = ref<HTMLElement | null>(null)
const imageElement = ref<HTMLImageElement | null>(null)
const imageScale = ref(1)
const imageX = ref(0)
const imageY = ref(0)
const dragging = ref(false)
let dragPointer: number | null = null
let dragX = 0
let dragY = 0
const imageTransform = computed(() => ({
  transform: `translate(${imageX.value}px, ${imageY.value}px) scale(${imageScale.value})`,
  cursor: imageScale.value > 1 ? dragging.value ? 'grabbing' : 'grab' : 'zoom-in',
}))
function stopImageDrag() {
  if (dragPointer !== null && imageElement.value?.hasPointerCapture(dragPointer)) {
    imageElement.value.releasePointerCapture(dragPointer)
  }
  dragPointer = null
  dragging.value = false
}
function resetImageTransform() {
  stopImageDrag()
  imageScale.value = 1
  imageX.value = 0
  imageY.value = 0
}
function clampImagePosition() {
  const area = imageArea.value
  const image = imageElement.value
  if (!area || !image) return
  imageX.value = clampPhotoOffset(imageX.value, image.offsetWidth, area.clientWidth, imageScale.value)
  imageY.value = clampPhotoOffset(imageY.value, image.offsetHeight, area.clientHeight, imageScale.value)
}
function zoomImage(event: WheelEvent) {
  if (isVideo.value || !imageElement.value?.complete || !imageElement.value.naturalWidth || !imageArea.value) return
  event.preventDefault()
  stopImageDrag()
  const bounds = imageArea.value.getBoundingClientRect()
  const delta = event.deltaY * (event.deltaMode === 1 ? 16 : event.deltaMode === 2 ? bounds.height : 1)
  const nextScale = photoWheelScale(imageScale.value, delta)
  imageX.value = zoomPhotoOffset(imageX.value, event.clientX - bounds.left - bounds.width / 2, imageScale.value, nextScale)
  imageY.value = zoomPhotoOffset(imageY.value, event.clientY - bounds.top - bounds.height / 2, imageScale.value, nextScale)
  imageScale.value = nextScale
  if (nextScale === 1) resetImageTransform()
  else clampImagePosition()
}
function startImageDrag(event: PointerEvent) {
  if (event.button !== 0 || imageScale.value <= 1 || isVideo.value || dragPointer !== null) return
  event.preventDefault()
  dragPointer = event.pointerId
  dragX = event.clientX
  dragY = event.clientY
  dragging.value = true
  imageElement.value?.setPointerCapture(event.pointerId)
}
function moveImage(event: PointerEvent) {
  if (dragPointer !== event.pointerId) return
  imageX.value += event.clientX - dragX
  imageY.value += event.clientY - dragY
  dragX = event.clientX
  dragY = event.clientY
  clampImagePosition()
}
watch([() => currentPhoto.value?.id, () => props.show], resetImageTransform)
useResizeObserver(imageArea, clampImagePosition)
useResizeObserver(imageElement, clampImagePosition)

watch(() => props.initialIndex, (val) => {
  currentIndex.value = val
})

watch(() => props.show, (val, wasVisible) => {
  if (val) {
    viewerZIndex.value = nextZIndex()
    document.body.style.overflow = 'hidden'
  } else if (wasVisible) {
    document.body.style.overflow = ''
  }
}, { immediate: true })

function close() {
  showInfo.value = false
  emit('update:show', false)
}

function prev() {
  if (currentIndex.value > 0) {
    currentIndex.value--
  }
}

function next() {
  if (currentIndex.value < props.photos.length - 1) {
    currentIndex.value++
  }
}

const likeCounts = ref<Record<number, number>>({})
const likeCount = computed(() => currentPhoto.value
  ? Math.max(currentPhoto.value.likeCount ?? 0, likeCounts.value[currentPhoto.value.id] ?? 0)
  : 0)

const liking = ref(false)
const favoriting = ref(false)
async function likePhoto() {
  const photo = currentPhoto.value
  if (!photo || liking.value) return
  liking.value = true
  try {
    const { data } = await photoApi.like(photo.id)
    likeCounts.value[photo.id] = Math.max(data.likeCount, likeCounts.value[photo.id] ?? 0)
  } catch {
    ElMessage.error('点赞失败，请重试')
  } finally { liking.value = false }
}

async function toggleFavorite() {
  const photo = currentPhoto.value
  if (!photo || favoriting.value) return
  favoriting.value = true
  try {
    const favorite = !photo.favorite
    await photoStore.updatePhoto(photo.id, { favorite })
    photo.favorite = favorite
  } catch { ElMessage.error('收藏更新失败，请重试') }
  finally { favoriting.value = false }
}

async function deletePhoto() {
  if (!currentPhoto.value) return
  try {
    await ElMessageBox.confirm('确定将这张照片移入回收站吗？', '删除照片', {
      type: 'warning',
      confirmButtonText: '移入回收站',
      cancelButtonText: '取消',
      customClass: 'mv-message-box',
    })
  } catch { return }
  const photo = currentPhoto.value
  try {
    await photoApi.delete(photo.id)
  } catch (e) {
    ElMessage.error('删除失败，请重试')
    return
  }
  // Remove from photos array
  const idx = props.photos.findIndex(p => p.id === photo.id)
  if (idx !== -1) {
    props.photos.splice(idx, 1)
  }
  // If no photos left, close viewer
  if (props.photos.length === 0) {
    close()
    return
  }
  // Adjust index
  if (currentIndex.value >= props.photos.length) {
    currentIndex.value = props.photos.length - 1
  }
}

async function openAlbumPicker() {
  if (!currentPhoto.value) return
  showAlbumPicker.value = true
  showCreateAlbum.value = false
  newAlbumName.value = ''
  loadingAlbums.value = true
  try {
    const { data } = await albumApi.list()
    albums.value = data
  } finally {
    loadingAlbums.value = false
  }
}

async function addToAlbum(albumId: number) {
  if (!currentPhoto.value || addingToAlbum.value) return
  addingToAlbum.value = true
  try {
    await albumApi.addPhoto(albumId, currentPhoto.value.id)
    showAlbumPicker.value = false
  } catch (e) {
    ElMessage.error('添加失败，请重试')
  } finally {
    addingToAlbum.value = false
  }
}

async function createAndAdd() {
  if (!currentPhoto.value || !newAlbumName.value.trim() || creatingAlbum.value) return
  creatingAlbum.value = true
  try {
    const { data: newAlbum } = await albumApi.create({ name: newAlbumName.value.trim(), type: 'VIRTUAL' })
    await albumApi.addPhoto(newAlbum.id, currentPhoto.value.id)
    showAlbumPicker.value = false
  } catch (e) {
    ElMessage.error('创建失败，请重试')
  } finally {
    creatingAlbum.value = false
  }
}

function handleKeydown(e: KeyboardEvent) {
  if (!props.show) return
  if (e.key === 'Escape' && showAlbumPicker.value) {
    showAlbumPicker.value = false
    return
  }
  if (e.defaultPrevented || e.isComposing || e.repeat || e.ctrlKey || e.metaKey || e.altKey) return
  const target = e.target
  if (target instanceof HTMLElement && (target.isContentEditable
    || target.closest('input, textarea, select, [role="textbox"], [role="combobox"]'))) return
  if (showAlbumPicker.value || document.querySelector('.el-overlay-message-box')) return
  const key = e.key.toLowerCase()
  if (key === 'f' || key === 'g') {
    e.preventDefault()
    if (key === 'f') void toggleFavorite()
    else void likePhoto()
    return
  }
  if (e.key === 'Escape') {
    if (showInfo.value) showInfo.value = false
    else close()
  }
  if (e.key === 'ArrowLeft') prev()
  if (e.key === 'ArrowRight') next()
}

onMounted(() => {
  window.addEventListener('keydown', handleKeydown)
})

onUnmounted(() => {
  stopImageDrag()
  window.removeEventListener('keydown', handleKeydown)
  document.body.style.overflow = ''
})
</script>

<template>
  <Teleport to="body">
    <Transition name="viewer">
      <div v-if="show" class="viewer-overlay" :style="{ zIndex: viewerZIndex }" @click.self="close">
        <!-- Top toolbar -->
        <div class="viewer-topbar glass">
          <div class="topbar-left">
            <span class="counter">{{ currentIndex + 1 }} / {{ photos.length }}</span>
          </div>
          <div class="topbar-right">
            <el-button v-if="currentPhoto" class="ep-control toolbar-btn" @click="likePhoto" :disabled="liking" title="点赞 (G)" :aria-label="`点赞，当前 ${likeCount} 个赞`">
              <svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M7 10v10H3V10h4Zm0 0 5-7a2 2 0 0 1 2 2v4h5a2 2 0 0 1 2 2.4l-1.5 7A2 2 0 0 1 17.5 20H7" />
              </svg>
              <span class="toolbar-label">点赞 {{ likeCount }}</span>
            </el-button>
            <el-button class="ep-control toolbar-btn" @click="toggleFavorite" :disabled="favoriting" :title="currentPhoto?.favorite ? '取消收藏 (F)' : '收藏照片 (F)'" :aria-label="currentPhoto?.favorite ? '取消收藏' : '收藏照片'" :aria-pressed="Boolean(currentPhoto?.favorite)">
              <svg v-if="currentPhoto?.favorite" viewBox="0 0 24 24" fill="#ff453a" width="22" height="22">
                <path d="M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35z" />
              </svg>
              <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="22" height="22">
                <path d="M20.84 4.61a5.5 5.5 0 00-7.78 0L12 5.67l-1.06-1.06a5.5 5.5 0 00-7.78 7.78l1.06 1.06L12 21.23l7.78-7.78 1.06-1.06a5.5 5.5 0 000-7.78z" />
              </svg>
              <span class="toolbar-label">{{ currentPhoto?.favorite ? '已收藏' : '收藏' }}</span>
            </el-button>
            <el-button class="ep-control toolbar-btn" :loading="indexingPhoto" @click="showAiPicker = true" title="选择 AI 检测项目" aria-label="选择 AI 检测项目">AI</el-button>
            <el-button class="ep-control toolbar-btn" @click="openAiChat" title="与模型讨论照片">AI 对话</el-button>
            <el-button class="ep-control toolbar-btn" @click="openSampleEditor(previewDetailedCaption || '')">训练样本</el-button>
            <el-tag v-if="completedAiIndexes > 0" type="success" effect="dark" size="small">
              AI 索引完成 · {{ completedAiIndexes }} 项
            </el-tag>
            <el-button class="ep-control toolbar-btn" @click="openAlbumPicker" title="添加到相册" aria-label="添加到相册">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="22" height="22">
                <path d="M12 5v14M5 12h14" />
              </svg>
              <span class="toolbar-label">加入相册</span>
            </el-button>
            <el-button type="danger" class="ep-control toolbar-btn danger" @click="deletePhoto" title="移入回收站" aria-label="移入回收站">
              <svg viewBox="0 0 24 24" fill="currentColor" width="22" height="22">
                <path d="M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z" />
              </svg>
              <span class="toolbar-label">删除</span>
            </el-button>
            <el-button class="ep-control toolbar-btn" @click="showInfo = !showInfo" :title="showInfo ? '隐藏照片信息' : '显示照片信息'" aria-label="照片信息" :aria-expanded="showInfo">
              <svg viewBox="0 0 24 24" fill="currentColor" width="22" height="22">
                <path d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm1 15h-2v-6h2v6zm0-8h-2V7h2v2z" />
              </svg>
              <span class="toolbar-label">信息</span>
            </el-button>
            <el-button class="ep-control toolbar-btn" @click="close" title="关闭预览（Esc）" aria-label="关闭预览">
              <svg viewBox="0 0 24 24" fill="currentColor" width="20" height="20">
                <path d="M18.3 5.71a1 1 0 00-1.42 0L12 10.59 7.12 5.71a1 1 0 00-1.42 1.42L10.59 12l-4.89 4.88a1 1 0 101.42 1.42L12 13.41l4.88 4.89a1 1 0 001.42-1.42L13.41 12l4.89-4.88a1 1 0 000-1.41z" />
              </svg>
              <span class="toolbar-label">关闭</span>
            </el-button>
          </div>
        </div>

        <div class="viewer-body">
          <div class="viewer-media">
            <!-- Image area -->
            <div ref="imageArea" class="viewer-image-area" @wheel="zoomImage">
              <el-button class="ep-control nav-btn prev-btn" @click="prev" :disabled="currentIndex <= 0">
                <svg viewBox="0 0 24 24" fill="currentColor" width="28" height="28">
                  <path d="M15.41 7.41L14 6l-6 6 6 6 1.41-1.41L10.83 12z" />
                </svg>
              </el-button>

              <div class="viewer-image-wrapper">
                <video
                  v-if="isVideo && currentPhoto && (!hideViewerMedia || currentPhoto.originalUrl)"
                  :src="currentPhoto.originalUrl || (hideViewerMedia ? '' : currentPhoto.thumbnailUrl || '')"
                  class="viewer-video"
                  controls
                  autoplay
                  playsinline
                  preload="auto"
                />
                <span v-else-if="currentPhoto && hideViewerMedia" class="image-placeholder">图片已隐藏</span>
                <img v-else-if="currentPhoto" ref="imageElement" :key="currentPhoto.id" :style="imageTransform" :draggable="false" @dragstart.prevent @load="clampImagePosition" @pointerdown="startImageDrag" @pointermove="moveImage" @pointerup="stopImageDrag" @pointercancel="stopImageDrag" @lostpointercapture="stopImageDrag" :src="currentPhoto.originalUrl || currentPhoto.thumbnailUrl || '/placeholder.png'" class="viewer-img" />
              </div>

              <el-button class="ep-control nav-btn next-btn" @click="next" :disabled="currentIndex >= photos.length - 1">
                <svg viewBox="0 0 24 24" fill="currentColor" width="28" height="28">
                  <path d="M8.59 16.59L10 18l6-6-6-6-1.41 1.41L13.17 12z" />
                </svg>
              </el-button>
            </div>

            <div v-if="!isVideo && currentPhoto" class="zoom-status">
              <span>{{ Math.round(imageScale * 100) }}% · 滚轮缩放<span v-if="imageScale > 1"> · 左键拖动</span></span>
              <button v-if="imageScale > 1" type="button" @click="resetImageTransform">重置</button>
            </div>
            <div v-if="previewDetailedCaption || previewCommunityCaption || previewGemmaCaption || previewBaseCaption || previewCaption" class="caption-bar" aria-label="AI 图片描述">
              <p v-if="previewDetailedCaption"><span>Qwen 原版详细描述</span> {{ previewDetailedCaption }}</p>
              <p v-if="previewCommunityCaption"><span>Qwen 社区版详细描述</span> {{ previewCommunityCaption }}</p>
              <p v-if="previewGemmaCaption"><span>Gemma 详细描述</span> {{ gemmaDisplayCaption(previewGemmaCaption) }}</p>
              <p v-if="previewBaseCaption"><span>基础描述</span> {{ previewBaseCaption }}</p>
              <p v-if="previewCaption"><span>高级描述</span> {{ previewCaption }}</p>
            </div>

          </div>
          <Transition name="info-slide">
            <aside v-if="showInfo && currentPhoto" class="info-panel" aria-label="照片信息">
              <header class="info-heading">
                <h2>照片信息</h2>
                <p>{{ currentPhoto.originalFilename || '照片 #' + currentPhoto.id }}</p>
              </header>
              <section class="info-section">
                <h3>拍摄与文件</h3>
                <dl>
                  <div class="info-row" v-if="currentPhoto.exifDate"><dt>拍摄时间</dt><dd>{{ new Date(currentPhoto.exifDate).toLocaleString('zh-CN') }}</dd></div>
                  <div class="info-row" v-if="currentPhoto.width && currentPhoto.height"><dt>尺寸</dt><dd>{{ currentPhoto.width }} × {{ currentPhoto.height }}</dd></div>
                  <div class="info-row" v-if="currentPhoto.fileSize != null"><dt>文件大小</dt><dd>{{ (currentPhoto.fileSize / 1024).toLocaleString('zh-CN', { maximumFractionDigits: 1 }) }} KB</dd></div>
                  <div class="info-row" v-if="currentPhoto.gpsLat != null && currentPhoto.gpsLng != null"><dt>坐标</dt><dd>{{ currentPhoto.gpsLat.toFixed(4) }}, {{ currentPhoto.gpsLng.toFixed(4) }}</dd></div>
                  <div class="info-row" v-if="photoDetails?.sourceFolderName"><dt>来源目录</dt><dd>{{ photoDetails.sourceFolderName }}</dd></div>
                </dl>
              </section>
              <section class="info-section">
                <h3>AI 识别</h3>
                <dl>
                  <div v-if="photoDetails?.detailedCaption || previewDetailedCaption" class="info-text"><dt>Qwen 原版详细描述</dt><dd>{{ previewDetailedCaption || photoDetails?.detailedCaption }}</dd></div>
                  <div v-if="photoDetails?.detailedCaptionAbliterated || previewCommunityCaption" class="info-text"><dt>Qwen 社区版详细描述</dt><dd>{{ previewCommunityCaption || photoDetails?.detailedCaptionAbliterated }}</dd></div>
                  <div v-if="photoDetails?.gemmaSummary" class="info-text"><dt>Gemma 简略描述</dt><dd>{{ photoDetails.gemmaSummary }}</dd></div>
                  <div v-if="photoDetails?.gemmaBehavior" class="info-text"><dt>Gemma 行为</dt><dd>{{ photoDetails.gemmaBehavior }}</dd></div>
                  <div v-if="photoDetails?.gemmaDescription" class="info-text"><dt>Gemma 完整描述</dt><dd>{{ photoDetails.gemmaDescription }}</dd></div>
                  <div v-if="photoDetails?.gemmaParseStatus === 'INVALID'" class="info-text"><dt>Gemma 提取状态</dt><dd>未能识别结构化结果，已保留模型原文，请调整指令后重试。</dd></div>
                  <div v-if="photoDetails?.detailedCaptionGemma || previewGemmaCaption" class="info-text"><dt>Gemma 原始输出</dt><dd>{{ previewGemmaCaption || photoDetails?.detailedCaptionGemma }}</dd></div>
                  <div v-if="photoDetails?.baseCaption || previewBaseCaption" class="info-text"><dt>基础描述</dt><dd>{{ photoDetails?.baseCaptionZh || previewBaseCaption || photoDetails?.baseCaption }}</dd></div>
                  <div v-if="photoDetails?.baseCaptionZh && photoDetails.baseCaption" class="info-text"><dt>基础描述英文原文</dt><dd>{{ photoDetails.baseCaption }}</dd></div>
                  <div v-if="photoDetails?.aiCaption || previewCaption" class="info-text"><dt>高级描述</dt><dd>{{ photoDetails?.aiCaptionZh || previewCaption || photoDetails?.aiCaption }}</dd></div>
                  <div v-if="photoDetails?.aiCaptionZh && photoDetails.aiCaption" class="info-text"><dt>英文原文</dt><dd>{{ photoDetails.aiCaption }}</dd></div>
                  <div v-if="photoDetails?.ocrText || currentPhoto.ocrText" class="info-text"><dt>识别文字</dt><dd>{{ photoDetails?.ocrText || currentPhoto.ocrText }}</dd></div>
                  <div v-if="photoDetails?.tags.length" class="info-text"><dt>标签</dt><dd>{{ photoDetails.tags.map(tag => tag.name).filter(Boolean).join('、') }}</dd></div>
                  <div v-if="photoDetails?.people.length" class="info-text"><dt>人物</dt><dd>{{ photoDetails.people.map(person => person.name || '未命名人物 #' + person.id).join('、') }}</dd></div>
                </dl>
                <p v-if="detailStatus === 'loading'" role="status">正在读取照片详情…</p>
                <p v-else-if="detailStatus === 'failed'" role="status">无法读取完整照片详情。</p>
                <p v-else-if="!previewDetailedCaption && !previewCommunityCaption && !previewGemmaCaption && !photoDetails?.detailedCaption && !photoDetails?.detailedCaptionAbliterated && !photoDetails?.detailedCaptionGemma && !previewBaseCaption && !photoDetails?.baseCaption && !photoDetails?.aiCaption && !previewCaption && !photoDetails?.ocrText && !currentPhoto.ocrText && !photoDetails?.tags.length && !photoDetails?.people.length">暂无识别信息。</p>
              </section>
              <section v-if="currentPhoto.note" class="info-section">
                <h3>备注</h3>
                <p class="info-note">{{ currentPhoto.note }}</p>
              </section>
            </aside>
          </Transition>
        </div>

        <el-dialog append-to-body v-model="showAiChat" title="与模型讨论照片" width="min(600px, 94vw)" class="mv-dialog">
          <el-select v-model="chatModel" :loading="chatModelsLoading" :disabled="chatBusy || chatSaving || !chatModels.length" aria-label="对话模型" placeholder="请选择模型" @change="initializeChatSession">
            <el-option v-for="model in chatModels" :key="model.name" :label="chatModelLabels[model.name as ChatModel]" :value="model.name" />
          </el-select>
          <p class="chat-intro">每个模型保留独立对话，回答时参考照片和最近 4 条消息（每条最多 1000 字）。切换照片后重新开始。</p>
          <p v-if="!chatModelsLoading && !chatModels.length" class="chat-empty">请先在模型管理中启用 Qwen 或 Gemma 视觉模型。</p>
          <div class="chat-history" aria-live="polite">
            <p v-if="!chatMessages.length" class="chat-empty">可以询问照片里的衣着、姿势或场景细节。</p>
            <article v-for="(item, index) in chatMessages" :key="index" class="chat-message" :class="item.role">
              <strong>{{ item.role === 'user' ? '你' : chatModelLabels[chatModel] }}</strong>
              <p>{{ item.content }}</p>
              <el-button v-if="item.role === 'assistant'" link type="primary" :loading="chatSaving" @click="saveChatCaption(item.content)">保存为详细描述</el-button>
              <el-button v-if="item.role === 'assistant'" link type="primary" @click="openSampleEditor(item.content, chatMessages[index - 1]?.role === 'user' ? chatMessages[index - 1].content : '', chatModelLabels[chatModel])">保存为训练样本</el-button>
            </article>
            <p v-if="chatBusy" class="chat-empty" role="status">{{ chatModelLabels[chatModel] }} 正在思考，请稍候…</p>
          </div>
          <el-input v-model="chatInput" type="textarea" :rows="3" maxlength="400" show-word-limit
            placeholder="输入你想了解或调整的内容" :disabled="chatBusy" aria-label="对照片提问" />
          <template #footer>
            <el-button :disabled="chatBusy" @click="chatMessages = []; chatInput = ''">清空对话</el-button>
            <el-button type="primary" :disabled="!chatInput.trim() || !chatModels.length || chatModelsLoading" :loading="chatBusy" @click="sendAiChat">发送</el-button>
          </template>
        </el-dialog>
        <el-dialog append-to-body v-model="sampleDialog" title="照片描述训练样本" width="min(640px, 94vw)" class="mv-dialog">
          <div class="sample-content">
            <p class="chat-intro">样本按当前账号保存。填写原始指令和你认可的最终描述，确认后的样本可用于后续整理。</p>
            <el-form label-position="top">
              <el-form-item label="指令"><el-input v-model="sampleForm.instruction" type="textarea" :rows="2" maxlength="5000" placeholder="填写生成该回答时的指令" /></el-form-item>
              <el-form-item label="模型原始回答"><el-input v-model="sampleForm.originalAnswer" type="textarea" :rows="3" maxlength="10000" /></el-form-item>
              <el-form-item label="修正后的最终描述"><el-input v-model="sampleForm.correctedAnswer" type="textarea" :rows="4" maxlength="10000" /></el-form-item>
              <el-form-item label="模型"><el-input v-model="sampleForm.modelName" maxlength="120" /></el-form-item>
              <el-form-item label="样本状态"><el-select v-model="sampleForm.status"><el-option label="待确认" value="DRAFT" /><el-option label="已确认" value="CONFIRMED" /><el-option label="排除" value="EXCLUDED" /></el-select></el-form-item>
            </el-form>
            <el-button type="primary" :loading="sampleSaving" @click="saveSample">{{ sampleId ? '保存修改' : '保存样本' }}</el-button>
            <section class="sample-list" v-loading="sampleLoading">
              <h3>这张照片的样本（{{ samples.length }}）</h3>
              <article v-for="sample in samples" :key="sample.id" class="sample-row">
                <div><strong>{{ { DRAFT: '待确认', CONFIRMED: '已确认', EXCLUDED: '排除' }[sample.status] }}</strong><p>{{ sample.correctedAnswer }}</p></div>
                <div><el-button link type="primary" @click="editSample(sample)">编辑</el-button><el-button link type="danger" @click="deleteSample(sample)">删除</el-button></div>
              </article>
              <p v-if="!sampleLoading && !samples.length" class="chat-intro">暂无样本</p>
            </section>
          </div>
        </el-dialog>
        <el-dialog append-to-body v-model="showAiPicker" title="选择 AI 检测项目" width="min(480px, 92vw)" class="mv-dialog">
          <p>选择要处理的项目。详细描述会重新生成，其他已有结果会保留。</p>
          <el-checkbox-group v-model="selectedAiStages" style="display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 8px; margin-top: 16px">
            <el-checkbox v-for="item in aiStageOptions" :key="item.value" :value="item.value">{{ item.label }}</el-checkbox>
          </el-checkbox-group>
          <template #footer>
            <el-button @click="showAiPicker = false">取消</el-button>
            <el-button type="primary" :disabled="!selectedAiStages.length" :loading="indexingPhoto" @click="indexCurrentPhoto">开始检测</el-button>
          </template>
        </el-dialog>
        <el-dialog append-to-body v-model="showAlbumPicker" title="添加到相册" width="460px" class="mv-dialog album-picker-dialog">
              <!-- Create new album -->
              <div v-if="showCreateAlbum" class="create-album-row">
                <el-input
                  v-model="newAlbumName"
                  placeholder="输入相册名称"
                  @keyup.enter="createAndAdd"
                />
                <el-button
                  type="primary"
                  @click="createAndAdd"
                  :disabled="!newAlbumName.trim() || creatingAlbum"
                >
                  {{ creatingAlbum ? '创建中...' : '创建并添加' }}
                </el-button>
              </div>
              <el-button v-else class="ep-control create-album-btn" @click="showCreateAlbum = true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="20" height="20">
                  <path d="M12 5v14M5 12h14" />
                </svg>
                <span>新建相册</span>
              </el-button>

              <!-- Album list -->
              <div class="album-list" v-if="!loadingAlbums">
                <el-button
                  v-for="album in albums"
                  :key="album.id"
                  class="ep-control album-item"
                  @click="addToAlbum(album.id)"
                  :disabled="addingToAlbum"
                >
                  <div class="album-thumb">
                    <img v-if="!hideImages && album.coverPhotoUrl" :src="album.coverPhotoUrl" alt="" />
                    <svg v-else viewBox="0 0 24 24" fill="currentColor" width="24" height="24">
                      <path d="M4 6H2v14c0 1.1.9 2 2 2h14v-2H4V6zm16-4H8c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zm0 14H8V4h12v12z" />
                    </svg>
                  </div>
                  <div class="album-info">
                    <span class="album-name">{{ album.name }}</span>
                    <span class="album-count">{{ album.photoCount }} 张</span>
                  </div>
                </el-button>
              </div>
              <div v-else class="picker-loading">
                <div class="loading-spinner"></div>
              </div>
        </el-dialog>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.viewer-overlay {
  position: fixed;
  inset: 0;
  background: #000;
  display: flex;
  flex-direction: column;
}

.viewer-overlay .viewer-topbar {
  background: #181a1f;
  border-bottom: 1px solid #393d45;
  gap: 12px;
  flex-wrap: wrap;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 8px 12px;
  padding-top: calc(8px + var(--safe-top, 0px));
  z-index: 10;
  border-bottom: 0.5px solid var(--glass-border);
}

.topbar-left {
  display: flex;
  align-items: center;
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  justify-content: flex-end;
}

/* Keep preview controls legible across light, dark and glass themes. */
.viewer-overlay .topbar-right .toolbar-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  width: auto;
  min-width: 72px;
  height: 42px;
  padding: 0 12px;
  margin: 0;
  border-radius: 10px;
  border: 1px solid #555b66;
  background: #2b3039;
  color: #fff;
  box-shadow: none;
  white-space: nowrap;
}

.toolbar-btn svg {
  width: 22px;
  height: 22px;
  flex: 0 0 22px;
}

.toolbar-label {
  font-size: 13px;
  font-weight: 500;
  line-height: 1;
}

.viewer-overlay .topbar-right .toolbar-btn:hover {
  background: #414956;
  border-color: #919baa;
}

.viewer-overlay .topbar-right .toolbar-btn:focus-visible {
  outline: 2px solid #86bdff;
  outline-offset: 3px;
}

.viewer-overlay .topbar-right .toolbar-btn.danger {
  color: #ffaaa5;
}

.viewer-overlay .topbar-right .toolbar-btn.danger:hover {
  background: #542d31;
}

@media (max-width: 600px) {
  .topbar-right { gap: 6px; }
  .viewer-overlay .topbar-right .toolbar-btn {
    min-width: 44px;
    height: 52px;
    padding: 6px 8px;
    flex-direction: column;
    gap: 5px;
  }
  .toolbar-label { font-size: 12px; }
}

.counter {
  font-size: 14px;
  font-weight: 500;
  color: rgba(255, 255, 255, 0.7);
}

.viewer-image-area {
  flex: 1;
  min-height: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  position: relative;
  overflow: hidden;
}

.viewer-image-wrapper {
  max-width: 100%;
  max-height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
}

.viewer-img {
  touch-action: none;
  transform-origin: center;
  max-width: 100%;
  max-height: 80vh;
  object-fit: contain;
  user-select: none;
  -webkit-user-drag: none;
}

.viewer-video {
  max-width: 100%;
  max-height: 80vh;
  object-fit: contain;
  outline: none;
}

.nav-btn {
  position: absolute;
  top: 50%;
  transform: translateY(-50%);
  width: 44px;
  height: 44px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.1);
  backdrop-filter: blur(10px);
  color: white;
  border: none;
  cursor: pointer;
  transition: background 0.2s, opacity 0.2s;
  z-index: 5;
}

.nav-btn:hover {
  background: rgba(255, 255, 255, 0.2);
}

.nav-btn:disabled {
  opacity: 0.2;
  cursor: default;
}

.prev-btn { left: 16px; }
.next-btn { right: 16px; }

.viewer-body {
  position: relative;
  display: flex;
  flex: 1;
  min-height: 0;
  overflow: hidden;
}
.viewer-media {
  position: relative;
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}
.info-panel {
  flex: 0 0 min(360px, 36vw);
  min-width: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 22px;
  background: #181a1f;
  color: #f0f2f5;
  border-left: 1px solid #393d45;
}
.info-heading h2 { margin: 0; font-size: 20px; }
.info-heading p { color: #b9c0cb; overflow-wrap: anywhere; }
.info-section { padding: 16px 0; border-top: 1px solid #393d45; }
.info-section h3 { margin: 0 0 12px; font-size: 14px; }
.info-section dl { margin: 0; font-size: 13px; }
.info-section dt { color: #b9c0cb; }
.info-section dd { margin: 0; overflow-wrap: anywhere; }
.info-section p { margin: 8px 0 0; font-size: 13px; }
.info-row { display: grid; grid-template-columns: 66px 1fr; gap: 8px; padding: 5px 0; }
.info-text + .info-text { margin-top: 12px; }
.info-text dd { margin-top: 4px; white-space: pre-wrap; }
.info-note { white-space: pre-wrap; overflow-wrap: anywhere; }
.info-slide-enter-active, .info-slide-leave-active { transition: opacity .18s ease, transform .18s ease; }
.info-slide-enter-from, .info-slide-leave-to { opacity: 0; transform: translateX(24px); }

@media (max-width: 768px) {
  .info-panel { position: absolute; z-index: 2; inset: 0 0 0 auto; width: min(360px, 86vw); }
}
@media (prefers-reduced-motion: reduce) {
  .info-slide-enter-active, .info-slide-leave-active { transition: none; }
}

.chat-intro { color: var(--text-secondary); font-size: 13px; margin: 0 0 12px; }
.chat-history { max-height: 42vh; overflow-y: auto; display: grid; gap: 10px; margin-bottom: 14px; }
.chat-message { padding: 10px 12px; border-radius: 12px; background: var(--bg-tertiary); color: var(--text-primary); }
.chat-message.user { background: var(--accent-soft); }
.chat-message strong { font-size: 12px; color: var(--text-secondary); }
.chat-message p { margin: 5px 0 0; white-space: pre-wrap; overflow-wrap: anywhere; line-height: 1.6; }
.chat-empty { color: var(--text-secondary); font-size: 13px; }
.sample-content { max-height: 70vh; overflow-y: auto; padding-right: 4px; }
.sample-list { margin-top: 20px; border-top: 1px solid var(--separator); padding-top: 14px; }
.sample-list h3 { font-size: 14px; margin: 0 0 12px; }
.sample-row { display: flex; justify-content: space-between; gap: 12px; padding: 12px 0; border-bottom: 1px solid var(--separator); }
.sample-row p { white-space: pre-wrap; overflow-wrap: anywhere; margin: 5px 0 0; }
.sample-row > div:first-child { min-width: 0; }
.sample-row > div:last-child { display: flex; flex-shrink: 0; }

.caption-bar {
  max-width: min(720px, 80vw);
  max-height: 20vh;
  overflow: auto;
  margin: 0 auto 12px;
  padding: 8px 14px;
  border-radius: 10px;
  background: rgba(0, 0, 0, 0.68);
  color: #fff;
  text-align: center;
}
.advanced-caption-toggle { --el-checkbox-text-color: #e4e7ed; margin-right: 0; }
.caption-bar span { color: #bbb; font-size: 12px; }
.caption-bar p { margin: 4px 0 0; overflow-wrap: anywhere; }
.zoom-status {
  align-self: center;
  margin: 0 0 12px;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 8px 12px;
  border-radius: 8px;
  background: rgba(24, 26, 31, 0.9);
  color: #fff;
  font-size: 12px;
  white-space: nowrap;
}
.zoom-status button {
  border: 1px solid #747e8d;
  border-radius: 5px;
  padding: 3px 8px;
  background: #303844;
  color: #fff;
  cursor: pointer;
}

/* Transitions */
.viewer-enter-active,
.viewer-leave-active {
  transition: opacity 0.25s ease;
}
.viewer-enter-from,
.viewer-leave-to {
  opacity: 0;
}

@media (max-width: 768px) {
  .nav-btn {
    display: none;
  }

  .viewer-img {
    max-width: 100%;
    max-height: 75vh;
  }

  .viewer-video {
    max-width: 100%;
    max-height: 75vh;
  }
}

/* Album picker */
.album-picker-overlay {
  position: fixed;
  inset: 0;
  z-index: 10000;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(0, 0, 0, 0.5);
}

.album-picker {
  width: 340px;
  max-height: 70vh;
  border-radius: var(--radius-lg);
  padding: 0;
  border: 0.5px solid var(--glass-border);
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.picker-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 16px 16px 12px;
  border-bottom: 0.5px solid var(--glass-border);
}

.picker-title {
  font-size: 17px;
  font-weight: 600;
  color: var(--text-primary);
}

.picker-close {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  color: var(--text-secondary);
  background: var(--bg-tertiary);
}

.create-album-row {
  display: flex;
  gap: 8px;
  padding: 12px 16px;
  border-bottom: 0.5px solid var(--glass-border);
}

.album-name-input {
  flex: 1;
  height: 36px;
  padding: 0 12px;
  background: var(--bg-primary);
  border: 1px solid var(--separator);
  border-radius: 8px;
  color: var(--text-primary);
  font-size: 14px;
  font-family: inherit;
  outline: none;
}

.album-name-input:focus {
  border-color: var(--accent);
}

.create-confirm-btn {
  height: 36px;
  padding: 0 14px;
  background: var(--accent);
  color: white;
  border-radius: 8px;
  font-size: 13px;
  font-family: inherit;
  white-space: nowrap;
}

.create-confirm-btn:disabled {
  opacity: 0.5;
}

.create-album-btn {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 12px 16px;
  color: var(--accent);
  font-size: 14px;
  border-bottom: 0.5px solid var(--glass-border);
}

.album-list {
  overflow-y: auto;
  max-height: 40vh;
}

.album-item {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  padding: 10px 16px;
  text-align: left;
}

.album-item:hover {
  background: var(--bg-tertiary);
}

.album-item:disabled {
  opacity: 0.5;
}

.album-thumb {
  width: 40px;
  height: 40px;
  border-radius: 8px;
  overflow: hidden;
  background: var(--bg-tertiary);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  color: var(--text-tertiary);
}

.album-thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.album-info {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.album-name {
  font-size: 15px;
  font-weight: 500;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.album-count {
  font-size: 12px;
  color: var(--text-secondary);
}

.picker-loading {
  display: flex;
  justify-content: center;
  padding: 32px;
}

.loading-spinner {
  width: 24px;
  height: 24px;
  border: 2.5px solid var(--bg-tertiary);
  border-top-color: var(--accent);
  border-radius: 50%;
  animation: spin 0.7s linear infinite;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}
</style>
