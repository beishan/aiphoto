<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useResizeObserver } from '@vueuse/core'
import { ElMessage } from 'element-plus'
import { settingApi } from '@/api/settingApi'
import { taskApi, type TaskPhotoFilter, type TaskPhotoResult, type TaskPhotoStatus } from '@/api/taskApi'
import { photoApi } from '@/api/photoApi'
import { hideImages } from '@/composables/imageVisibility'
import type { Photo, PhotoDetail } from '@/types'
import PhotoViewer from './PhotoViewer.vue'

const props = defineProps<{ taskId: number; revision: number; planned?: number; running: boolean; visible: boolean }>()
const imagePreferenceKeys = {
  list: 'ai_task_show_list_images',
  detail: 'ai_task_show_detail_image',
} as const
type ImagePane = keyof typeof imagePreferenceKeys
const imagePreferences = ref<Record<ImagePane, boolean | null>>({ list: null, detail: null })
const imagePreferenceLoading = ref(true)
const imagePreferenceError = ref(false)
const imagePreferenceSaving = ref<Record<ImagePane, boolean>>({ list: false, detail: false })
const listImagesVisible = computed(() => !imagePreferenceLoading.value && (imagePreferences.value.list ?? !hideImages.value))
const detailImageVisible = computed(() => !imagePreferenceLoading.value && (imagePreferences.value.detail ?? !hideImages.value))

function readImagePreference(value?: string) {
  return value === 'true' ? true : value === 'false' ? false : null
}

async function loadImagePreference() {
  imagePreferenceLoading.value = true
  imagePreferenceError.value = false
  try {
    const { data } = await settingApi.getAll()
    const shared = readImagePreference(data.ai_task_show_images)
    imagePreferences.value = {
      list: readImagePreference(data[imagePreferenceKeys.list]) ?? shared,
      detail: readImagePreference(data[imagePreferenceKeys.detail]) ?? shared,
    }
  } catch {
    imagePreferenceError.value = true
  } finally {
    imagePreferenceLoading.value = false
  }
}

async function saveImagePreference(pane: ImagePane, value: string | number | boolean) {
  if (typeof value !== 'boolean' || imagePreferenceLoading.value || imagePreferenceSaving.value[pane]) return
  imagePreferenceSaving.value[pane] = true
  try {
    await settingApi.update({ [imagePreferenceKeys[pane]]: String(value) })
    imagePreferences.value[pane] = value
    if (pane === 'detail' && !value) viewer.value = false
  } catch {
    ElMessage.error('保存图片显示设置失败，请重试')
  } finally {
    imagePreferenceSaving.value[pane] = false
  }
}

onMounted(loadImagePreference)

const pageSizes = [6, 12, 24, 48]
const pageSizeMode = ref<number | 'auto'>('auto')
const photoList = ref<HTMLElement | null>(null)
const visibleListHeight = ref(0)
useResizeObserver(photoList, ([entry]) => { visibleListHeight.value = entry.contentRect.height })
const autoPageSize = computed(() => {
  if (!visibleListHeight.value) return pageSizes[0]
  // Each row is 52px high with a 5px gap between rows.
  return Math.max(1, Math.min(48, Math.floor((visibleListHeight.value + 5) / 57)))
})
const pageSize = computed(() => pageSizeMode.value === 'auto' ? autoPageSize.value : pageSizeMode.value)
const photoStatus: Record<TaskPhotoStatus, string> = {
  PENDING: '未处理', RUNNING: '处理中', COMPLETED: '已完成',
  FAILED: '失败', STOPPED: '已停止', UNKNOWN: '状态未记录',
}
const stageLabels: Record<string, string> = {
  storage: '读取照片', clip: '语义向量', clip_large: '增强语义向量', insightface: '人脸与人物',
  yolo: '物体识别', ocr: 'OCR 文字', blip_base: '基础描述', blip: 'BLIP-2',
  qwen_caption: 'Qwen 原版', qwen_abliterated: 'Qwen 社区版', gemma_caption: 'Gemma',
  translation_base: '基础描述翻译', translation: '高级描述翻译',
}
const stageLabelsByStatus: Record<string, string> = {
  pending: '等待处理', running: '处理中', completed: '本次完成',
  failed: '失败', stopped: '已停止', existing: '已有索引', disabled: '模型未启用', skipped: '无需处理',
}
const filters: { value: TaskPhotoFilter; label: string }[] = [
  { value: 'all', label: '全部状态' },
  { value: 'processed', label: '已处理' },
  ...Object.entries(photoStatus).map(([value, label]) => ({ value: value as TaskPhotoStatus, label })),
]
const captionTabs = [
  { key: 'base', label: '基础描述' }, { key: 'blip', label: 'BLIP-2' },
  { key: 'qwen', label: 'Qwen 原版' }, { key: 'community', label: 'Qwen 社区版' },
  { key: 'gemma', label: 'Gemma' },
]
const selectedTab = ref('base')
const filter = ref<TaskPhotoFilter>('all')
const page = ref(1)
const total = ref(0)
const pages = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)))
const entries = ref<TaskPhotoResult[]>([])
const thumbnails = ref<Record<number, Photo>>({})
const selectedId = ref<number | null>(null)
const selected = computed(() => entries.value.find(entry => entry.photoId === selectedId.value))
const photo = ref<PhotoDetail | null>(null)
const listLoading = ref(false)
const listError = ref(false)
const detailLoading = ref(false)
const detailError = ref(false)
const reload = ref(0)
const viewer = ref(false)
const previewPhotos = computed<Photo[]>(() => photo.value ? [{ ...photo.value, tags: photo.value.tags.map(tag => tag.name) }] : [])
const stages = computed(() => parseFields(selected.value?.stagesJson))
const errors = computed(() => parseFields(selected.value?.errorsJson))
const ocrLines = computed(() => (photo.value?.ocrText ?? '')
  .split(/\r\n|[\r\n]/)
  .map(line => line.trim())
  .filter(Boolean))
const ocrPreview = computed(() => ocrLines.value.join(' '))
const captions = computed(() => ({
  base: photo.value?.baseCaptionZh || photo.value?.baseCaption,
  blip: photo.value?.aiCaptionZh || photo.value?.aiCaption,
  qwen: photo.value?.detailedCaption,
  community: photo.value?.detailedCaptionAbliterated,
}))

function parseFields(value?: string | null): Record<string, string> {
  try { return JSON.parse(value || '{}') ?? {} }
  catch { return {} }
}

function updateFilter(value: TaskPhotoFilter) {
  filter.value = value
  page.value = 1
}

function updatePageSize(size: number | 'auto') {
  pageSizeMode.value = size
  page.value = 1
}

watch(autoPageSize, (size, previousSize) => {
  if (pageSizeMode.value !== 'auto') return
  const selectedOffset = entries.value.findIndex(entry => entry.photoId === selectedId.value)
  const anchor = (page.value - 1) * previousSize + Math.max(0, selectedOffset)
  page.value = Math.floor(anchor / size) + 1
})

watch([page, filter, pageSize, () => props.revision, reload, () => props.visible], async ([currentPage, status, size, , , visible], previous, onCleanup) => {
  if (!visible) return
  let active = true
  onCleanup(() => { active = false })
  if (currentPage !== previous[0] || status !== previous[1] || size !== previous[2] || listError.value) listLoading.value = true
  listError.value = false
  try {
    const { data } = await taskApi.listPhotos(props.taskId, currentPage - 1, size, status)
    if (!active) return
    total.value = data.totalElements
    if (currentPage > pages.value) {
      page.value = pages.value
      return
    }
    entries.value = data.content
    if (!entries.value.some(entry => entry.photoId === selectedId.value)) {
      selectedId.value = entries.value[0]?.photoId ?? null
    }
  } catch {
    if (active) listError.value = true
  } finally {
    if (active) listLoading.value = false
  }
}, { immediate: true })

watch([() => entries.value.map(entry => entry.photoId).join(','), listImagesVisible], async ([ids, imagesVisible], _old, onCleanup) => {
  let active = true
  onCleanup(() => { active = false })
  thumbnails.value = {}
  if (!ids || !imagesVisible) return
  const photoIds = ids.split(',').map(Number)
  for (let offset = 0; active && offset < photoIds.length; offset += 8) {
    const results = await Promise.allSettled(photoIds.slice(offset, offset + 8).map(id => photoApi.get(id)))
    if (active) {
      for (const result of results) {
        if (result.status === 'fulfilled') thumbnails.value[result.value.data.id] = result.value.data
      }
    }
  }
})

watch([selectedId, () => selected.value?.status, () => selected.value?.stagesJson, reload, () => props.visible], async ([id, , , , visible], _old, onCleanup) => {
  if (!visible) return
  let active = true
  onCleanup(() => { active = false })
  if (photo.value?.id !== id) photo.value = null
  detailError.value = false
  detailLoading.value = id != null && !photo.value
  if (id == null) return
  try {
    const { data } = await photoApi.getDetail(id)
    if (active) photo.value = data
  } catch {
    if (active) detailError.value = true
  } finally {
    if (active) detailLoading.value = false
  }
})

function statusType(status: TaskPhotoStatus) {
  return status === 'COMPLETED' ? 'success' : status === 'FAILED' ? 'danger'
    : status === 'RUNNING' ? 'warning' : 'info'
}

function filename(entry: TaskPhotoResult) {
  return entry.filename || thumbnails.value[entry.photoId]?.originalFilename || `照片 #${entry.photoId}`
}
</script>

<template>
  <div class="task-photo-layout">
    <section class="task-photo-list" aria-label="任务照片">
      <header class="photo-pane-header">
        <h3>任务照片</h3>
        <el-select :model-value="filter" aria-label="筛选照片状态" class="photo-filter" @change="updateFilter">
          <el-option v-for="option in filters" :key="option.value" :label="option.label" :value="option.value" />
        </el-select>
      </header>
      <div class="photo-display-control">
        <span>显示缩略图</span>
        <el-switch aria-label="显示缩略图" :model-value="listImagesVisible"
          :loading="imagePreferenceLoading || imagePreferenceSaving.list" @change="saveImagePreference('list', $event)" />
      </div>
      <el-button v-if="imagePreferenceError" link type="primary" :disabled="imagePreferenceSaving.list || imagePreferenceSaving.detail" @click="loadImagePreference">重新读取图片设置</el-button>
      <div ref="photoList" v-loading="listLoading" class="photo-entries">
        <button v-for="entry in entries" :key="entry.photoId" type="button" class="photo-entry"
          :class="{ selected: entry.photoId === selectedId }" :aria-pressed="entry.photoId === selectedId"
          @click="selectedId = entry.photoId">
          <img v-if="listImagesVisible && thumbnails[entry.photoId]?.thumbnailUrl"
            :src="thumbnails[entry.photoId].thumbnailUrl!" loading="lazy" alt="">
          <span v-else class="photo-placeholder">{{ listImagesVisible ? '照片' : '已隐藏' }}</span>
          <span class="photo-name" :title="filename(entry)">{{ filename(entry) }}</span>
          <el-tag size="small" :type="statusType(entry.status)">{{ photoStatus[entry.status] }}</el-tag>
        </button>
        <p v-if="listError" class="photo-message" role="alert">读取任务照片失败。<el-button link type="primary" @click="reload++">重试</el-button></p>
        <p v-else-if="!listLoading && !entries.length" class="photo-message">
          {{ filter !== 'all' ? '没有符合该状态的照片。' : running ? '正在准备任务照片清单。' : '此任务没有可浏览的逐图记录。' }}
        </p>
      </div>
      <nav class="photo-pager" aria-label="任务照片分页">
        <el-button size="small" :disabled="listLoading || page <= 1" @click="page--">上一页</el-button>
        <span>第 {{ page }} / {{ pages }} 页</span>
        <el-button size="small" :disabled="listLoading || page >= pages" @click="page++">下一页</el-button>
      </nav>
      <div class="photo-page-options">
        <el-select size="small" :model-value="pageSizeMode" aria-label="每页照片数" class="photo-page-size" @change="updatePageSize">
          <el-option value="auto" :label="`自动 · ${autoPageSize} 张`" />
          <el-option v-for="size in pageSizes" :key="size" :label="`每页 ${size} 张`" :value="size" />
        </el-select>
        <span>共 {{ total }} 张</span>
      </div>
      <p v-if="filter === 'all' && planned && total < planned" class="photo-message">
        {{ running ? '已列出' : '此任务已记录' }} {{ total }} / {{ planned }} 张照片
      </p>
    </section>

    <section v-loading="detailLoading" class="task-photo-detail" aria-label="照片索引结果">
      <template v-if="selected">
        <header class="photo-pane-header">
          <h3>{{ filename(selected) }}</h3>
          <el-tag :type="statusType(selected.status)">{{ photoStatus[selected.status] }}</el-tag>
        </header>
        <div class="photo-display-control">
          <span>显示详情图片</span>
          <el-switch aria-label="显示详情图片" :model-value="detailImageVisible"
            :loading="imagePreferenceLoading || imagePreferenceSaving.detail" @change="saveImagePreference('detail', $event)" />
        </div>
        <button v-if="detailImageVisible && photo && (photo.thumbnailUrl || photo.originalUrl)" type="button"
          class="photo-preview" aria-label="打开照片预览" @click="viewer = true">
          <img :src="(photo.thumbnailUrl || photo.originalUrl)!" alt="">
        </button>
        <p v-if="detailError" class="photo-message" role="alert">无法读取已保存的照片结果。<el-button link type="primary" @click="reload++">重试</el-button></p>
        <div class="photo-results">
          <h4>识别结果</h4>
          <div v-if="Object.keys(stages).length" class="photo-chips">
            <el-tag v-for="(status, key) in stages" :key="key" size="small"
              :type="status === 'failed' ? 'danger' : ['completed', 'existing'].includes(status) ? 'success' : 'info'">
              {{ stageLabels[key] ?? key }} · {{ stageLabelsByStatus[status] ?? status }}
            </el-tag>
          </div>
          <p v-else class="photo-message">暂无该照片的阶段记录。</p>
          <dl v-if="Object.keys(errors).length" class="photo-errors">
            <div v-for="(error, key) in errors" :key="key"><dt>{{ stageLabels[key] ?? key }}</dt><dd>{{ error }}</dd></div>
          </dl>
          <template v-if="photo">
            <div class="photo-chips">
              <el-tag v-for="tag in photo.tags.filter(tag => tag.source === 'AI')" :key="tag.id" size="small">{{ tag.name }}</el-tag>
            </div>
            <p class="photo-message">人脸 {{ photo.faceCount ?? '—' }} 张<span v-if="photo.people.length"> · {{ photo.people.map(person => person.name || `人物 #${person.id}`).join('、') }}</span></p>
            <details v-if="ocrLines.length" :key="photo.id" class="photo-ocr">
              <summary>OCR 文字<span class="ocr-preview"> · {{ ocrPreview }}</span></summary>
              <p class="ocr-text" tabindex="0" aria-label="OCR 识别文字">{{ ocrLines.join('\n') }}</p>
            </details>
            <h4>已保存的描述</h4>
            <el-tabs v-model="selectedTab" aria-label="描述模型">
              <el-tab-pane v-for="tab in captionTabs" :key="tab.key" :label="tab.label" :name="tab.key">
                <template v-if="tab.key === 'gemma'">
                  <p v-if="photo.gemmaSummary" class="caption-text">简略描述：{{ photo.gemmaSummary }}</p>
                  <p v-if="photo.gemmaBehavior" class="caption-text">行为：{{ photo.gemmaBehavior }}</p>
                  <p v-if="photo.gemmaDescription" class="caption-text">{{ photo.gemmaDescription }}</p>
                  <p v-if="photo.gemmaParseStatus === 'INVALID'" class="photo-message">结构化解析失败，已保留原文。</p>
                  <details v-if="photo.detailedCaptionGemma"><summary>查看原始输出</summary><p class="caption-text">{{ photo.detailedCaptionGemma }}</p></details>
                  <p v-else-if="!photo.gemmaDescription && !photo.gemmaSummary && !photo.gemmaBehavior" class="photo-message">暂无描述</p>
                </template>
                <p v-else class="caption-text">{{ captions[tab.key as keyof typeof captions] || '暂无描述' }}</p>
              </el-tab-pane>
            </el-tabs>
          </template>
        </div>
      </template>
      <p v-else class="photo-message">选择一张照片查看识别结果。</p>
    </section>
    <PhotoViewer v-if="detailImageVisible && viewer && previewPhotos.length" v-model:show="viewer" :photos="previewPhotos" :initial-index="0" media-visibility="show" />
  </div>
</template>

<style scoped>
.task-photo-layout { display: grid; grid-template-columns: minmax(270px, 34%) minmax(0, 1fr); min-height: 0; gap: 16px; }
.task-photo-list, .task-photo-detail { min-width: 0; padding: 14px; border: 1px solid var(--separator); border-radius: 12px; }
.task-photo-list { display: flex; flex-direction: column; min-height: 0; background: var(--bg-tertiary); }
.task-photo-list > :not(.photo-entries) { flex-shrink: 0; }
.task-photo-detail { min-height: 0; overflow-y: auto; }
.photo-pane-header, .photo-pager { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.photo-pane-header h3 { margin: 0; font-size: 16px; overflow-wrap: anywhere; }
.photo-display-control { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-top: 8px; font-size: 13px; }
.photo-filter { width: 120px; flex-shrink: 0; }
.photo-entries { flex: 1 1 auto; display: grid; align-content: start; gap: 5px; margin: 12px 0; min-height: 52px; overflow-y: auto; }
.photo-entry { display: grid; min-height: 52px; grid-template-columns: 52px minmax(0, 1fr) auto; align-items: center; text-align: left; gap: 8px; padding: 6px; border: 1px solid transparent; border-radius: 8px; background: transparent; color: var(--text-primary); cursor: pointer; }
.photo-entry:is(:hover, :focus-visible, .selected) { border-color: var(--el-color-primary); background: var(--el-color-primary-light-9); }
.photo-entry img, .photo-placeholder { width: 52px; height: 38px; object-fit: cover; border-radius: 5px; }
.photo-placeholder { display: grid; place-items: center; background: var(--bg-secondary); color: var(--text-secondary); font-size: 11px; }
.photo-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.photo-page-options { display: flex; justify-content: space-between; align-items: center; gap: 8px; margin-top: 8px; }
.photo-page-size { width: 105px; }
.photo-pager, .photo-page-options, .photo-message { color: var(--text-secondary); font-size: 13px; }
.photo-preview { display: block; width: 100%; padding: 0; margin-top: 12px; background: var(--bg-tertiary); border: 0; border-radius: 9px; overflow: hidden; cursor: zoom-in; }
.photo-preview img { display: block; width: 100%; height: clamp(130px, 22vh, 235px); object-fit: contain; }
.photo-results h4 { margin: 14px 0 8px; }
.photo-chips { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 8px; }
.photo-ocr {
  margin: 8px 0;
  padding: 8px 10px;
  border: 1px solid var(--separator);
  border-radius: 8px;
}
.photo-ocr summary {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  cursor: pointer;
}
.ocr-preview { color: var(--text-secondary); }
.photo-ocr[open] .ocr-preview { display: none; }
.ocr-text {
  max-height: 10rem;
  overflow: auto;
  margin: 8px 0 0;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  line-height: 1.45;
}
.caption-text, .photo-errors dd { white-space: pre-wrap; overflow-wrap: anywhere; }
.caption-text { margin: 8px 0; line-height: 1.6; }
.photo-errors { color: var(--el-color-danger); }
.photo-errors dd { margin: 3px 0 8px; }
@media (max-width: 700px) {
  .task-photo-layout { grid-template-columns: minmax(0, 1fr); }
  .task-photo-detail { overflow: visible; }
}
@media (max-width: 700px), (max-height: 530px) {
  .photo-entries { flex: none; height: clamp(180px, 36dvh, 420px); }
}
</style>
