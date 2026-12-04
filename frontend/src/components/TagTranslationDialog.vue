<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { tagApi } from '@/api/tagApi'
import type { Tag } from '@/types'

const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ applied: [] }>()
const pageSize = 12
const page = ref(1)
const total = ref(0)
const rows = ref<Tag[]>([])
const selected = ref<Tag[]>([])
const translations = ref<Record<number, string>>({})
const errors = ref<Record<number, string>>({})
const mergeSuggestions = ref<Record<number, string>>({})
const loading = ref(false)
const loadError = ref(false)
const generating = ref(false)
const saving = ref(false)
const busy = computed(() => loading.value || generating.value || saving.value)
const canApply = computed(() => selected.value.length > 0 && selected.value.every(tag =>
  /\p{Script=Han}/u.test(translations.value[tag.id] ?? '')))

onMounted(() => { void loadPage(1) })

async function loadPage(next: number) {
  if (loading.value) return
  loading.value = true
  loadError.value = false
  try {
    const { data } = await tagApi.englishPage(next - 1, pageSize)
    page.value = Math.min(next, Math.max(1, data.totalPages))
    const loaded = page.value === next ? data : (await tagApi.englishPage(page.value - 1, pageSize)).data
    total.value = loaded.totalElements
    selected.value = []
    translations.value = {}
    errors.value = {}
    mergeSuggestions.value = {}
    rows.value = loaded.content
  } catch {
    loadError.value = true
    ElMessage.error('读取英文标签失败')
  } finally { loading.value = false }
}

async function generate() {
  if (busy.value) return
  const batch = selected.value.slice()
  generating.value = true
  try {
    // Limit concurrent requests to the local inference service.
    for (let offset = 0; offset < batch.length; offset += 2) {
      await Promise.all(batch.slice(offset, offset + 2).map(async tag => {
        delete errors.value[tag.id]
        try {
          const { data } = await tagApi.previewTranslation(tag.id)
          if (data.originalName !== tag.name) {
            errors.value[tag.id] = '标签已变更，请刷新列表'
            return
          }
          translations.value[tag.id] = data.chineseName
          mergeSuggestions.value[tag.id] = data.merge ? data.chineseName : ''
        } catch (error: any) {
          errors.value[tag.id] = error?.response?.data?.message || '翻译失败，可编辑中文名或检查本地翻译模型'
        }
      }))
    }
  } finally { generating.value = false }
}

async function apply() {
  if (!canApply.value || busy.value) return
  const changes = selected.value.map(({ id, name }) => ({
    id, originalName: name, chineseName: translations.value[id].trim(),
  }))
  saving.value = true
  try {
    try {
      await ElMessageBox.confirm(
        `应用选中的 ${changes.length} 个中文名？如果中文标签已存在，照片关联将合并到该标签。`,
        '应用标签翻译', { confirmButtonText: '确认应用', cancelButtonText: '取消', type: 'warning' },
      )
    } catch { return }
    const { data } = await tagApi.applyTranslations(changes)
    ElMessage.success(`已应用 ${data.applied} 个标签翻译`)
    emit('applied')
    await loadPage(page.value)
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.message || '应用翻译失败，请刷新列表后重试')
  } finally { saving.value = false }
}
</script>

<template>
  <el-dialog v-model="visible" title="英文标签翻译" width="min(720px, 94vw)" append-to-body
    :close-on-click-modal="!busy" :close-on-press-escape="!busy" :show-close="!busy">
    <p>勾选英文标签，用本地模型生成中文名。确认前可以调整译名。</p>
    <div class="translation-actions">
      <el-button :loading="generating" :disabled="busy || !selected.length" @click="generate">自动翻译所选</el-button>
      <el-button :disabled="busy" @click="loadPage(page)">刷新</el-button>
    </div>
    <el-table v-loading="loading" :data="rows" row-key="id" stripe max-height="420"
      :empty-text="loadError ? '读取失败，请刷新' : '暂无英文标签'" @selection-change="selected = $event">
      <el-table-column type="selection" width="44" :selectable="() => !busy" />
      <el-table-column prop="name" label="英文标签" min-width="110" />
      <el-table-column prop="photoCount" label="照片数" width="72" />
      <el-table-column label="中文名" min-width="190">
        <template #default="{ row }">
          <el-input v-model="translations[row.id]" maxlength="50" :disabled="busy"
            :aria-label="`${row.name} 的中文名`" placeholder="生成后可修改" />
          <small v-if="errors[row.id]" class="translation-error">{{ errors[row.id] }}</small>
          <small v-else-if="mergeSuggestions[row.id] && mergeSuggestions[row.id] === translations[row.id]">已有同名标签，应用后合并</small>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination :current-page="page" :page-size="pageSize" :total="total" :disabled="busy"
      class="translation-pagination" layout="total, prev, pager, next" :pager-count="5" @current-change="loadPage" />
    <template #footer>
      <el-button :disabled="busy" @click="visible = false">关闭</el-button>
      <el-button type="primary" :disabled="!canApply || busy" :loading="saving" @click="apply">应用所选</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.translation-actions { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; }
.translation-actions .el-button { margin-left: 0; }
.translation-pagination { flex-wrap: wrap; margin-top: 12px; }
.translation-error { display: block; color: var(--el-color-danger); line-height: 1.4; }
</style>
