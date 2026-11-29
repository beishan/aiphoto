<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { photoApi } from '@/api/photoApi'
import { albumApi } from '@/api/albumApi'
import { normalizePage } from '@/api/pageResponse'
import { hideImages } from '@/composables/imageVisibility'
import type { Album, Photo } from '@/types'

type CaptionModel = 'qwen_caption' | 'qwen_abliterated' | 'gemma_caption' | 'blip' | 'blip_base' | 'ocr' | 'yolo' | 'insightface' | 'clip' | 'clip_large'
const modelLabels: Record<CaptionModel, string> = {
  qwen_caption: 'Qwen 原版', qwen_abliterated: 'Qwen 社区版', gemma_caption: 'Gemma 3 4B 社区版',
  blip: 'BLIP-2', blip_base: 'BLIP Base',
  ocr: 'OCR 文字识别', yolo: 'YOLO 目标检测', insightface: 'InsightFace 人脸识别',
  clip: 'Chinese-CLIP ViT-B/16', clip_large: 'Chinese-CLIP ViT-L/14',
}
const descriptionModels = ['qwen_caption', 'qwen_abliterated', 'gemma_caption', 'blip', 'blip_base']
interface TestResult { photo: Photo; status: 'waiting' | 'running' | 'completed' | 'failed'; text: string }
interface TestRound { model: CaptionModel; prompt: string; results: TestResult[] }
const props = defineProps<{ show: boolean; model: CaptionModel; prompt: string; defaultPrompt: string }>()
const emit = defineEmits<{ 'update:show': [value: boolean]; select: [model: CaptionModel, prompt: string] }>()
const albums = ref<Album[]>([])
const source = ref('all')
const photos = ref<Photo[]>([])
const selected = ref<Record<number, Photo>>({})
const page = ref(1)
const total = ref(0)
const loading = ref(false)
const running = ref(false)
const prompt = ref('')
const rounds = ref<TestRound[]>([])
const pageSize = 24
let loadSequence = 0

watch(() => props.show, async visible => {
  if (!visible) return
  prompt.value = props.prompt
  try { albums.value = (await albumApi.list()).data }
  catch { ElMessage.error('加载相册失败') }
  await loadPhotos()
})

async function loadPhotos() {
  const sequence = ++loadSequence
  loading.value = true
  try {
    if (source.value === 'all') {
      const { data } = await photoApi.list(page.value - 1, pageSize)
      if (sequence !== loadSequence) return
      photos.value = data.content
      total.value = data.totalElements
    } else if (source.value === 'favorites' || source.value === 'liked') {
      const response = source.value === 'favorites'
        ? await photoApi.favorites(page.value - 1, pageSize)
        : await photoApi.liked(page.value - 1, pageSize)
      if (sequence !== loadSequence) return
      const data = normalizePage(response.data)
      photos.value = data.content
      total.value = data.totalElements
    } else {
      const id = Number(source.value.slice(6))
      const { data } = await albumApi.getPhotoPage(id, page.value - 1, pageSize)
      if (sequence !== loadSequence) return
      total.value = data.totalElements
      photos.value = data.content
    }
  } catch {
    if (sequence === loadSequence) ElMessage.error('加载照片失败')
  } finally {
    if (sequence === loadSequence) loading.value = false
  }
}

function changeAlbum() {
  page.value = 1
  void loadPhotos()
}
function changePage(value: number) {
  page.value = value
  void loadPhotos()
}
function togglePhoto(photo: Photo) {
  if (selected.value[photo.id]) {
    const next = { ...selected.value }
    delete next[photo.id]
    selected.value = next
  } else selected.value = { ...selected.value, [photo.id]: photo }
}
async function runTest() {
  const text = prompt.value.trim()
  const chosen = Object.values(selected.value)
  if ((!text && ['qwen_caption', 'qwen_abliterated', 'gemma_caption'].includes(props.model)) || !chosen.length || running.value) return
  const round: TestRound = {
    model: props.model,
    prompt: text,
    results: chosen.map(photo => ({ photo, status: 'waiting', text: '' })),
  }
  rounds.value.unshift(round)
  const activeRound = rounds.value[0]
  running.value = true
  try {
    for (const result of activeRound.results) {
      result.status = 'running'
      try {
        result.text = (await photoApi.testCaption(result.photo.id, activeRound.model, text)).data.caption
        result.status = 'completed'
      } catch (error: any) {
        const status = error.response?.status
        const serverMessage = error.response?.data?.message || error.response?.data?.detail
        if (typeof serverMessage === 'string' && serverMessage.trim()) result.text = serverMessage
        else if (error.code === 'ECONNABORTED') result.text = '等待识别结果超时，请检查 AI 服务日志'
        else if (status === 502 || status === 503 || status === 504) result.text = `AI 服务暂不可用或响应超时（HTTP ${status}），请检查容器状态和日志`
        else if (status) result.text = `识别请求失败（HTTP ${status}），请检查服务日志`
        else result.text = '无法连接服务，请检查网络和服务状态'
        result.status = 'failed'
      }
    }
  } finally { running.value = false }
}
function useRound(round: TestRound) {
  if (!round.results.some(result => result.status === 'completed')) {
    ElMessage.warning('该轮没有成功结果，请先完成测试')
    return
  }
  emit('select', round.model, round.prompt)
}
</script>

<template>
  <el-dialog :model-value="show" append-to-body title="详细描述指令测试" width="min(1040px, 96vw)"
    @update:model-value="emit('update:show', $event)">
    <div class="prompt-test">
      <p class="test-help">当前模型：{{ modelLabels[model] }}。测试结果仅用于比较。</p>
      <section>
        <div class="section-heading">
          <strong>选择照片</strong>
          <el-select v-model="source" aria-label="照片来源" style="width: 200px" @change="changeAlbum">
            <el-option label="所有照片" value="all" />
            <el-option label="收藏照片" value="favorites" />
            <el-option label="点赞照片" value="liked" />
            <el-option v-for="album in albums" :key="album.id" :label="'相册 · ' + album.name" :value="'album:' + album.id" />
          </el-select>
        </div>
        <p class="test-help">已选择 {{ Object.keys(selected).length }} 张，可跨页和相册选择。
          <el-button v-if="Object.keys(selected).length" link type="primary" @click="selected = {}">清空选择</el-button>
        </p>
        <div v-loading="loading" class="photo-picker">
          <button v-for="photo in photos" :key="photo.id" type="button" class="photo-option"
            :class="{ selected: !!selected[photo.id] }" :aria-pressed="!!selected[photo.id]"
            :aria-label="photo.originalFilename || '照片 #' + photo.id" @click="togglePhoto(photo)">
            <img v-if="!hideImages && (photo.thumbnailUrl || photo.originalUrl)" :src="photo.thumbnailUrl || photo.originalUrl || ''" alt="" loading="lazy" />
            <span v-else class="photo-placeholder">{{ hideImages ? '图片已隐藏' : '暂无预览' }}</span>
            <span class="photo-name">{{ photo.originalFilename || '照片 #' + photo.id }}</span>
            <span v-if="selected[photo.id]" class="photo-check">✓</span>
          </button>
          <p v-if="!loading && !photos.length" class="test-help">没有照片</p>
        </div>
        <el-pagination v-if="total > pageSize" :current-page="page" :page-size="pageSize" :total="total"
          layout="total, prev, pager, next" @current-change="changePage" />
      </section>
      <section class="test-editor">
        <strong v-if="descriptionModels.includes(model)">测试指令</strong>
        <div v-if="descriptionModels.includes(model)"><el-button size="small" @click="prompt = defaultPrompt">模型默认</el-button>
          <el-button size="small" @click="prompt = props.prompt">已保存指令</el-button></div>
        <p v-if="model === 'blip' || model === 'blip_base'" class="test-help">留空使用模型默认描述，BLIP 系列主要使用英文提示和输出。选用的指令用于后续测试。</p>
        <el-input v-if="descriptionModels.includes(model)" v-model="prompt" type="textarea" :rows="4" maxlength="2000" show-word-limit aria-label="测试指令" />
        <p v-else class="test-help">该模型直接分析照片并返回识别结果。</p>
        <el-button type="primary" :loading="running" :disabled="(!prompt.trim() && ['qwen_caption', 'qwen_abliterated', 'gemma_caption'].includes(model)) || !Object.keys(selected).length" @click="runTest">
          {{ running ? '正在识别' : '开始测试' }}
        </el-button>
      </section>
      <section v-if="rounds.length" class="rounds">
        <h3>测试记录</h3>
        <article v-for="(round, index) in rounds" :key="rounds.length - index" class="round-card">
          <div class="section-heading">
            <strong>第 {{ rounds.length - index }} 轮 · {{ modelLabels[round.model] }}</strong>
            <el-button v-if="descriptionModels.includes(round.model)" link type="primary" @click="useRound(round)">选用此轮指令</el-button>
          </div>
          <p v-if="descriptionModels.includes(round.model)" class="round-prompt">{{ round.prompt || '模型默认指令' }}</p>
          <div v-for="result in round.results" :key="result.photo.id" class="round-result">
            <img v-if="!hideImages && (result.photo.thumbnailUrl || result.photo.originalUrl)" :src="result.photo.thumbnailUrl || result.photo.originalUrl || ''" alt="" />
            <div v-else class="result-placeholder">{{ hideImages ? '图片已隐藏' : '暂无预览' }}</div>
            <div><strong>{{ result.photo.originalFilename || '照片 #' + result.photo.id }}</strong>
              <p :class="{ error: result.status === 'failed' }">{{ result.status === 'waiting' ? '等待识别' : result.status === 'running' ? '正在识别…' : result.text }}</p>
            </div>
          </div>
        </article>
      </section>
    </div>
  </el-dialog>
</template>

<style scoped>
.prompt-test { max-height: 75vh; overflow-y: auto; display: grid; gap: 20px; padding: 0 4px; }
.test-help { color: var(--text-secondary); font-size: 13px; line-height: 1.5; margin: 6px 0 10px; }
.section-heading { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.photo-picker { display: grid; grid-template-columns: repeat(auto-fill, minmax(90px, 1fr)); gap: 8px; min-height: 80px; margin: 8px 0 12px; }
.photo-option { position: relative; border: 2px solid transparent; border-radius: 9px; background: var(--bg-tertiary); overflow: hidden; padding: 0; color: var(--text-primary); cursor: pointer; min-width: 0; }
.photo-option.selected { border-color: var(--accent); }
.photo-option img, .photo-placeholder { width: 100%; aspect-ratio: 1; object-fit: cover; display: grid; place-items: center; font-size: 12px; }
.photo-name { display: block; padding: 4px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 11px; }
.photo-check { position: absolute; top: 4px; right: 4px; border-radius: 50%; width: 22px; height: 22px; background: var(--accent); color: white; line-height: 22px; }
.test-editor { display: grid; gap: 10px; justify-items: start; }
.test-editor :deep(.el-textarea) { width: 100%; }
.rounds { display: grid; gap: 12px; }
.rounds h3 { font-size: 15px; margin: 0; }
.round-card { border: 1px solid var(--separator); border-radius: 12px; padding: 14px; }
.round-prompt { margin: 10px 0; color: var(--text-secondary); white-space: pre-wrap; overflow-wrap: anywhere; }
.round-result { display: grid; grid-template-columns: 68px minmax(0, 1fr); gap: 12px; padding: 10px 0; border-top: 1px solid var(--separator); }
.round-result img, .result-placeholder { width: 68px; height: 68px; object-fit: cover; border-radius: 8px; background: var(--bg-tertiary); }
.result-placeholder { display: grid; place-items: center; font-size: 10px; }
.round-result strong { overflow-wrap: anywhere; }
.round-result p { margin: 5px 0 0; white-space: pre-wrap; overflow-wrap: anywhere; line-height: 1.6; }
.round-result .error { color: var(--danger); }
</style>
