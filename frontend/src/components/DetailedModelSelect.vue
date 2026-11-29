<script setup lang="ts">
import { onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { useSettingStore } from '@/stores/settingStore'

defineProps<{ disabled?: boolean }>()
const selected = defineModel<string[]>({ required: true })
const settings = useSettingStore()
let pendingSave = Promise.resolve()
const options = [
  { label: 'Qwen 原版', value: 'qwen_caption' },
  { label: 'Qwen 社区版', value: 'qwen_abliterated' },
  { label: 'Gemma 3 4B', value: 'gemma_caption' },
]

onMounted(async () => {
  if (!settings.loaded) await settings.fetchSettings()
  try {
    const saved = JSON.parse(settings.getSetting('ai_detailed_models', '[]'))
    if (Array.isArray(saved)) selected.value = saved.filter(item => options.some(option => option.value === item))
  } catch { selected.value = [] }
})

function save() {
  const value = JSON.stringify(selected.value)
  pendingSave = pendingSave.then(async () => {
    try { await settings.updateSettings({ ai_detailed_models: value }) }
    catch { ElMessage.error('保存详细描述模型选择失败') }
  })
}
</script>

<template>
  <el-select v-model="selected" multiple collapse-tags collapse-tags-tooltip :disabled="disabled"
    placeholder="选择详细描述模型" aria-label="详细描述模型" style="width: 220px" @change="save">
    <el-option v-for="option in options" :key="option.value" :label="option.label" :value="option.value" />
  </el-select>
</template>
